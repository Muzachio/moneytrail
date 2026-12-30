import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Account } from '@/api/accounts'
import type { Budget } from '@/api/budgets'
import type { ActivityItem, MemberBalance } from '@/api/groupSettlements'
import type { GroupExpense } from '@/api/groupExpenses'
import type { GroupSummary } from '@/api/groups'
import type { Transaction, TransactionPage } from '@/api/transactions'
import { testGroup, testMember } from './fakeGroups'
import {
  euros,
  inMemoryApi,
  type Method,
  type RequestInit,
  testUser,
} from './inMemoryApi'
import { OCTOBER_25, october } from '@/test/october'

/** What Ana records shows everywhere it does with the real API. */
describe('inMemoryApi', () => {
  beforeEach(() => {
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  /** Ana's October and her group with Rita, and short ways to ask for things. */
  function ana() {
    const data = october()
    const me = testMember({ userId: testUser.id, name: testUser.name })
    const rita = testMember({ name: 'Rita' })
    const group = testGroup({ name: 'Porto weekend', members: [rita, me] })
    const api = inMemoryApi({ ...data, groups: [group] })

    function ask<T>(method: Method, path: string, init: RequestInit = {}) {
      const key = { 'Idempotency-Key': crypto.randomUUID() }
      const answer = api.request(method, path, {
        ...init,
        params: { ...init.params, header: key },
      })
      expect(answer.code).toBeUndefined()
      return answer.data as T
    }
    const inGroup = { params: { path: { id: group.id } } }

    return {
      ...data,
      group,
      rita,
      ask,
      account: (name: string) =>
        ask<{ items: Account[] }>('GET', '/v1/accounts').items.find(
          (account) => account.name === name,
        )!,
      transactions: () => ask<TransactionPage>('GET', '/v1/transactions').items,
      groupBalance: () =>
        ask<{ items: GroupSummary[] }>('GET', '/v1/groups').items[0].myBalance,
      balances: () =>
        ask<{ items: MemberBalance[] }>(
          'GET',
          '/v1/groups/{id}/balances',
          inGroup,
        ).items,
      activity: () =>
        ask<{ items: ActivityItem[] }>(
          'GET',
          '/v1/groups/{id}/activity',
          inGroup,
        ).items,
      recordInMyAccounts: () =>
        ask('PUT', '/v1/groups/{id}/mirror', {
          ...inGroup,
          body: {
            categoryId: data.category('other').id,
            accountId: data.checking.id,
          },
        }),
      /** A dinner split equally between the two. */
      dinner: (amountMinor: number, paidBy: string) => ({
        amount: euros(amountMinor),
        occurredOn: '2026-10-25',
        description: 'Dinner in Porto',
        category: 'food',
        paidBy,
        split: {
          method: 'EQUALLY',
          members: [{ userId: testUser.id }, { userId: rita.userId }],
        },
      }),
      addExpense: (body: unknown) =>
        ask<GroupExpense>('POST', '/v1/groups/{id}/expenses', {
          ...inGroup,
          body,
        }),
      reverseExpense: (expenseId: string, replacement?: unknown) =>
        ask('POST', '/v1/groups/{id}/expenses/{expenseId}/reverse', {
          params: { path: { id: group.id, expenseId } },
          body: { replacement },
        }),
    }
  }

  it('moves the balance of the account when an expense is recorded, edited and reversed', () => {
    const { ask, account, category, wallet } = ana()
    const lunch = {
      type: 'EXPENSE',
      amount: euros(1000),
      occurredOn: '2026-10-25',
      description: 'Lunch',
      categoryId: category('food').id,
      accountId: wallet.id,
    }

    const { id } = ask<Transaction>('POST', '/v1/transactions', { body: lunch })
    expect(account('Wallet')).toMatchObject({
      balance: euros(3520),
      changeThisMonth: euros(-1000),
    })

    const reverse = '/v1/transactions/{id}/reverse'
    const { transaction } = ask<{ transaction: Transaction }>('POST', reverse, {
      params: { path: { id } },
      body: { replacement: { ...lunch, amount: euros(1200) } },
    })
    expect(account('Wallet').balance).toEqual(euros(3320))

    ask('POST', reverse, { params: { path: { id: transaction.id } } })
    expect(account('Wallet')).toMatchObject({
      balance: euros(4520),
      changeThisMonth: euros(0),
    })
  })

  it('moves both accounts of a transfer', () => {
    const { ask, account, checking, emergency } = ana()

    ask('POST', '/v1/transactions', {
      body: {
        type: 'TRANSFER',
        amount: euros(5000),
        occurredOn: '2026-10-25',
        description: 'Savings',
        fromAccountId: checking.id,
        toAccountId: emergency.id,
      },
    })

    expect(account('Everyday checking').balance).toEqual(euros(213437))
    expect(account('Emergency fund').balance).toEqual(euros(655000))
  })

  it("updates the list of groups and the group's activity", () => {
    const api = ana()

    const { id } = api.addExpense(api.dinner(3000, testUser.id))
    expect(api.groupBalance()).toEqual(euros(1500))
    expect(api.activity()[0]).toMatchObject({
      kind: 'EXPENSE_ADDED',
      actorId: testUser.id,
      description: 'Dinner in Porto',
      amount: euros(3000),
    })

    api.ask('POST', '/v1/groups/{id}/settlements', {
      params: { path: { id: api.group.id } },
      body: {
        amount: euros(500),
        occurredOn: '2026-10-25',
        from: api.rita.userId,
        to: testUser.id,
      },
    })
    expect(api.groupBalance()).toEqual(euros(1000))

    api.reverseExpense(id)
    expect(api.groupBalance()).toEqual(euros(-500))
    expect(api.activity().map(({ kind }) => kind)).toEqual(
      expect.arrayContaining([
        'EXPENSE_ADDED',
        'SETTLEMENT_RECORDED',
        'EXPENSE_REVERSED',
      ]),
    )
    // The list and the group's own page never disagree.
    expect(api.balances()).toContainEqual({
      userId: testUser.id,
      balance: api.groupBalance(),
    })
  })

  it("records Ana's share in her transactions while the group is recorded in her accounts", () => {
    const api = ana()
    const before = api.addExpense(api.dinner(1000, api.rita.userId))
    api.recordInMyAccounts()
    expect(api.account('Porto weekend').balance).toEqual(euros(-500))

    // She paid 30 euros, 15 of them for Rita.
    const { id } = api.addExpense(api.dinner(3000, testUser.id))
    expect(api.transactions()[0]).toMatchObject({
      description: 'Dinner in Porto',
      amount: euros(1500),
      categoryId: api.category('food').id,
      group: { groupEntryId: id, paid: euros(3000) },
    })
    expect(api.account('Everyday checking').balance).toEqual(euros(215437))
    expect(api.account('Porto weekend').balance).toEqual(euros(1000))

    // It was Rita who paid: nothing left Ana's account, and she owes her share.
    api.reverseExpense(id, api.dinner(3000, api.rita.userId))
    expect(api.account('Everyday checking').balance).toEqual(euros(218437))
    expect(api.account('Porto weekend').balance).toEqual(euros(-2000))

    // One from before it was on moves what she owes, and is none of her transactions.
    const count = api.transactions().length
    api.reverseExpense(before.id)
    expect(api.transactions()).toHaveLength(count)
    expect(api.account('Porto weekend').balance).toEqual(euros(-1500))
    expect(api.account('Porto weekend').balance).toEqual(api.groupBalance())
  })

  it('keeps a budget from the month it was set in until it changes', () => {
    const { ask, category, account } = ana()
    const food = { params: { path: { categoryId: category('food').id } } }
    const budgets = (month: string) =>
      ask<{ items: Budget[] }>('GET', '/v1/budgets', {
        params: { query: { month } },
      }).items

    ask('PUT', '/v1/budgets/{categoryId}', {
      ...food,
      body: { limit: euros(10000) },
    })
    expect(budgets('2026-09')).toEqual([])
    expect(budgets('2026-10')).toEqual([
      {
        categoryId: category('food').id,
        key: 'food',
        icon: 'utensils',
        limit: euros(10000),
        spent: euros(9442),
        left: euros(558),
      },
    ])

    // What is recorded counts, and the limit goes on into the next months.
    ask('POST', '/v1/transactions', {
      body: {
        type: 'EXPENSE',
        description: 'Groceries',
        amount: euros(1000),
        occurredOn: '2026-10-25',
        categoryId: category('food').id,
        accountId: account('Wallet').id,
      },
    })
    expect(budgets('2026-10')[0].left).toEqual(euros(-442))
    vi.setSystemTime(new Date('2026-11-10T12:00:00Z'))
    expect(budgets('2026-11')[0].spent).toEqual(euros(0))

    ask('DELETE', '/v1/budgets/{categoryId}', food)
    expect(budgets('2026-11')).toEqual([])
    expect(budgets('2026-10')).toHaveLength(1)
  })

  it.each([
    ['salary', false, 422, 'category_kind_mismatch'],
    ['food', true, 422, 'category_archived'],
    [undefined, false, 404, 'category_not_found'],
  ])(
    'refuses a budget for %s (archived: %s)',
    (key, archived, status, code) => {
      const data = october()
      if (key !== undefined) {
        data.category(key).archived = archived
      }
      const api = inMemoryApi(data)

      expect(
        api.request('PUT', '/v1/budgets/{categoryId}', {
          params: {
            path: {
              categoryId: key === undefined ? 'none' : data.category(key).id,
            },
          },
          body: { limit: euros(10000) },
        }),
      ).toEqual({ status, code })
    },
  )

  it('exports the transactions, one row for each account they move', async () => {
    const { ask, checking } = ana()
    const rows = async (query: Record<string, string>) => {
      const file = ask<Blob>('GET', '/v1/transactions/export', {
        params: { query },
      })
      return (await file.text()).trim().split('\r\n')
    }
    const month = { from: '2026-10-01', to: '2026-10-31' }

    const all = await rows({ ...month, language: 'en' })
    expect(all).toHaveLength(11)
    expect(all).toContain(
      '2026-10-25,Expense,Brunch,Food,Credit card,-18.40,EUR',
    )
    expect(all).toContain(
      '2026-10-23,Transfer,Emergency fund top-up,,Emergency fund,200.00,EUR',
    )

    expect(
      await rows({ ...month, accountId: checking.id, language: 'pt-PT' }),
    ).toContain(
      '2026-10-24;Despesa;Groceries;Alimentação;Everyday checking;-38,72;EUR',
    )
  })
})
