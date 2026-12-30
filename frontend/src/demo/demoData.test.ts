import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Account } from '@/api/accounts'
import type { Budget } from '@/api/budgets'
import type { MemberBalance } from '@/api/groupSettlements'
import type { TransactionPage } from '@/api/transactions'
import { budgetLevel } from '@/lib/budgets'
import { apiToday } from '@/lib/dates'
import { testUser } from './api/inMemoryApi'
import { demoApi } from './demoData'

function answer<T>(api: ReturnType<typeof demoApi>, path: string, id = '') {
  return api.request('GET', path, { params: { path: { id } } }).data as T
}

/** What the demo shows follows the day it is opened on. */
describe('demoApi', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it.each([
    ['the first day of a year', '2027-01-01'],
    ['the first day after a short month', '2027-03-01'],
    ['the last day of a short month', '2027-02-28'],
    ['the last day of a long month', '2026-12-31'],
    ['a day in between', '2026-10-25'],
  ])('has six months up to today on %s', (_, today) => {
    vi.setSystemTime(new Date(`${today}T08:00:00Z`))
    expect(apiToday()).toBe(today)
    const api = demoApi('en', today)

    const month = answer<TransactionPage>(api, '/v1/transactions')
    expect(month.summary.income.amountMinor).toBe(185000)
    expect(month.summary.spending.amountMinor).toBeGreaterThanOrEqual(65000)

    const days = api.transactions.map(({ occurredOn }) => occurredOn)
    expect(days.every((day) => day <= today)).toBe(true)
    expect(new Set(days.map((day) => day.slice(0, 7))).size).toBe(6)
    expect(
      api.transactions.every(
        ({ recordedAt }) => Date.parse(recordedAt) <= Date.now(),
      ),
    ).toBe(true)
    // One from a receipt, and the recurring ones go on from tomorrow.
    expect(
      api.transactions.filter(({ origin }) => origin?.kind === 'RECEIPT'),
    ).toHaveLength(1)
    // Last month's statement, imported into the main account.
    const [statement] = api.imports
    expect(
      api.transactions.filter(
        ({ origin }) => origin?.sourceId === statement.id,
      ),
    ).toHaveLength(statement.report!.recorded)
    expect(statement.report!.recorded).toBeGreaterThan(0)
    expect(Date.parse(statement.createdAt)).toBeLessThanOrEqual(Date.now())
    expect(api.recurringRules.every(({ nextOn }) => nextOn > today)).toBe(true)

    // Nobody would run an account like this into the red.
    const { items } = answer<{ items: Account[] }>(api, '/v1/accounts')
    for (const { type, balance } of items) {
      if (type !== 'CREDIT_CARD') {
        expect(balance.amountMinor).toBeGreaterThan(0)
      }
    }
  })

  it('leaves Ana with a debt to settle, the same everywhere', () => {
    vi.setSystemTime(new Date('2026-10-25T12:00:00Z'))
    const api = demoApi('en', '2026-10-25')
    const [group] = api.groups.groups

    const balances = answer<{ items: MemberBalance[] }>(
      api,
      '/v1/groups/{id}/balances',
      group.id,
    )

    expect(group.myBalance.amountMinor).toBe(-2550)
    expect(
      balances.items.find(({ userId }) => userId === testUser.id)?.balance,
    ).toEqual(group.myBalance)
  })

  it('ends a month with a budget close to its limit, one at 80% and one over', () => {
    vi.setSystemTime(new Date('2026-10-31T12:00:00Z'))
    const api = demoApi('en', '2026-10-31')

    const { items } = answer<{ items: Budget[] }>(api, '/v1/budgets')

    expect(items.map((budget) => [budget.key, budgetLevel(budget)])).toEqual([
      ['food', 'near'],
      ['transport', 'near'],
      ['leisure', 'over'],
    ])
  })

  it('has Ana write in Portuguese too', () => {
    const { transactions, groups } = demoApi('pt-PT', '2026-10-25')

    expect(transactions.map(({ description }) => description)).toContain(
      'Compras do supermercado',
    )
    expect(groups.groups[0].name).toBe('Fim de semana no Porto')
  })
})
