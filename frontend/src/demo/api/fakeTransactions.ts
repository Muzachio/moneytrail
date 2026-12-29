import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type {
  CategorySpending,
  IncomeAllocation,
  MonthTotals,
  ReportGrouping,
  SpendingReport,
} from '@/api/reports'
import type { Money } from '@/lib/money'
import type {
  MonthSummary,
  NewTransaction,
  Posting,
  TrailStep,
  Transaction,
  TransactionDetail,
  TransactionPage,
} from '@/api/transactions'
import { addMonths, apiToday, monthOf } from '@/lib/dates'

/** Why the fake refuses a request, as the API's problem `code`. */
export class Refused extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string) {
    super(code)
    this.status = status
    this.code = code
  }
}

/** What a transaction was recorded from, when it was not typed. */
type Link = Pick<Transaction, 'origin' | 'group'>

type Query = {
  month?: string
  type?: Transaction['type']
  accountId?: string
  categoryId?: string
  q?: string
  cursor?: string
  limit?: number
}

type ReportQuery = { from?: string; to?: string; groupBy?: ReportGrouping }

/**
 * The transactions of the in-memory API, with the rules of the real one that the pages rely on:
 * every version is kept, a reversal marks its version `reversed` and adds to the trail, the list
 * leaves reversed versions out, archived accounts and categories cannot be used by a new
 * transaction, but a correction may keep the ones it replaces, and what is recorded or reversed
 * moves the balance of its accounts. The balances given with the seed already count the seed.
 */
export function fakeTransactions(
  seed: Transaction[],
  accounts: Account[],
  categories: Category[],
  newId: () => string,
) {
  const versions = seed.map((transaction) => ({ ...transaction }))
  const trails = new Map<string, TrailStep[]>(
    versions.map((transaction) => [
      transaction.id,
      [
        {
          entryId: transaction.id,
          action: 'RECORDED',
          type: transaction.type,
          amount: transaction.amount,
          recordedAt: transaction.recordedAt,
        },
      ],
    ]),
  )

  const trailOf = (id: string) =>
    [...trails.values()].find((trail) =>
      trail.some((step) => step.entryId === id),
    ) ?? []

  const find = (id: string) => {
    const transaction = versions.find((version) => version.id === id)
    if (transaction === undefined) {
      throw new Refused(404, 'transaction_not_found')
    }
    return transaction
  }

  function postings(transaction: Transaction): Posting[] {
    const plus = transaction.amount
    const minus = { ...plus, amountMinor: -plus.amountMinor }
    switch (transaction.type) {
      case 'EXPENSE': {
        // Paid for others in a group too: the rest of what left the account is owed by them.
        const { paid = plus, groupAccountId } = transaction.group ?? {}
        const owed = paid.amountMinor - plus.amountMinor
        return [
          { accountId: transaction.categoryId!, amount: plus },
          ...(groupAccountId !== undefined && owed > 0
            ? [
                {
                  accountId: groupAccountId,
                  amount: { ...plus, amountMinor: owed },
                },
              ]
            : []),
          {
            accountId: transaction.accountId!,
            amount: { ...paid, amountMinor: -paid.amountMinor },
          },
        ]
      }
      case 'INCOME':
        return [
          { accountId: transaction.categoryId!, amount: minus },
          { accountId: transaction.accountId!, amount: plus },
        ]
      case 'TRANSFER':
        return [
          { accountId: transaction.toAccountId!, amount: plus },
          { accountId: transaction.fromAccountId!, amount: minus },
        ]
    }
  }

  /** Adds what a version moved to its accounts, or takes it back with `times` -1. */
  function move(transaction: Transaction, times: 1 | -1) {
    const thisMonth = transaction.occurredOn.startsWith(monthOf(apiToday()))
    for (const { accountId, amount } of postings(transaction)) {
      const account = accounts.find(({ id }) => id === accountId)
      // The other postings are the category's.
      if (account !== undefined) {
        const moved = times * amount.amountMinor
        account.balance = add(account.balance, moved)
        if (thisMonth) {
          account.changeThisMonth = add(account.changeThisMonth, moved)
        }
      }
    }
  }

  function detail(id: string): TransactionDetail {
    const transaction = find(id)
    const trail = trailOf(id)
    const current = versions.find(
      (version) =>
        !version.reversed && trail.some((step) => step.entryId === version.id),
    )
    return {
      transaction: { ...transaction },
      postings: postings(transaction),
      trail: trail.map((step) => ({ ...step })),
      ...(current && { currentId: current.id }),
    }
  }

  /** Archived accounts and categories may stay only on a correction that already used them. */
  function check(body: NewTransaction, replaced?: Transaction) {
    const kept = new Set(
      replaced === undefined
        ? []
        : [
            replaced.accountId,
            replaced.fromAccountId,
            replaced.toAccountId,
            replaced.categoryId,
          ],
    )
    const accountIds =
      body.type === 'TRANSFER'
        ? [body.fromAccountId, body.toAccountId]
        : [body.accountId]
    for (const id of accountIds) {
      const account = accounts.find((account) => account.id === id)
      if (account === undefined) {
        throw new Refused(422, 'account_not_found')
      }
      if (account.archived && !kept.has(id)) {
        throw new Refused(422, 'account_archived')
      }
    }
    if (body.type !== 'TRANSFER') {
      const category = categories.find(
        (category) => category.id === body.categoryId,
      )
      if (category === undefined) {
        throw new Refused(422, 'category_not_found')
      }
      if (category.kind !== body.type) {
        throw new Refused(422, 'category_kind_mismatch')
      }
      if (category.archived && !kept.has(category.id)) {
        throw new Refused(422, 'category_archived')
      }
    }
  }

  function version(body: NewTransaction & Link, edited: boolean): Transaction {
    return {
      ...body,
      description: body.description.trim(),
      id: newId(),
      recordedAt: new Date().toISOString(),
      edited,
      reversed: false,
    }
  }

  /** `origin` marks it recorded from something else, as a recurring rule records its occurrences. */
  function record(
    body: NewTransaction,
    origin?: Transaction['origin'],
  ): Transaction {
    check(body)
    return post({ ...body, ...(origin !== undefined && { origin }) })
  }

  /** Records without the checks: a share of a group is recorded whatever its category became. */
  function post(body: NewTransaction & Link): Transaction {
    const transaction = version(body, false)
    versions.push(transaction)
    move(transaction, 1)
    trails.set(transaction.id, [
      {
        entryId: transaction.id,
        action: 'RECORDED',
        type: transaction.type,
        amount: transaction.amount,
        recordedAt: transaction.recordedAt,
      },
    ])
    return { ...transaction }
  }

  function reverse(id: string, replacement?: NewTransaction) {
    const reversed = find(id)
    if (reversed.reversed) {
      throw new Refused(409, 'transaction_already_reversed')
    }
    if (replacement === undefined) {
      return correct(id)
    }
    check(replacement, reversed)
    // As the API: a correction keeps where the transaction came from, such as its receipt.
    const { origin } = reversed
    return correct(id, {
      ...replacement,
      ...(origin !== undefined && { origin }),
    })
  }

  /** Reverses a version, and records `replacement` in its place when there is one. */
  function correct(id: string, replacement?: NewTransaction & Link) {
    const reversed = find(id)
    const trail = trailOf(id)
    reversed.reversed = true
    move(reversed, -1)
    trail.push({
      entryId: newId(),
      action: 'REVERSED',
      type: reversed.type,
      amount: reversed.amount,
      recordedAt: new Date().toISOString(),
      reversesEntryId: id,
    })
    if (replacement === undefined) {
      return detail(id)
    }
    const correction = version(replacement, true)
    versions.push(correction)
    move(correction, 1)
    trail.push({
      entryId: correction.id,
      action: 'CORRECTED',
      type: correction.type,
      amount: correction.amount,
      recordedAt: correction.recordedAt,
    })
    return detail(correction.id)
  }

  /** A share of a group moves to another of the person's accounts (#94), as a correction of it. */
  function changeAccount(id: string, accountId: string) {
    const transaction = find(id)
    const { group } = transaction
    if (group === undefined) {
      throw new Refused(422, 'account_change_refused')
    }
    const field =
      transaction.type !== 'TRANSFER'
        ? 'accountId'
        : transaction.fromAccountId === group.groupAccountId
          ? 'toAccountId'
          : 'fromAccountId'
    return correct(id, { ...transaction, [field]: accountId })
  }

  function list({
    month = monthOf(apiToday()),
    type,
    accountId,
    categoryId,
    q,
    cursor,
    limit = 50,
  }: Query): TransactionPage {
    const needle = q?.trim().toLowerCase() ?? ''
    const matching = versions
      .filter(
        (transaction) =>
          !transaction.reversed &&
          transaction.occurredOn.startsWith(month) &&
          (type === undefined || transaction.type === type) &&
          (accountId === undefined ||
            postings(transaction).some(
              (posting) => posting.accountId === accountId,
            )) &&
          (categoryId === undefined || transaction.categoryId === categoryId) &&
          transaction.description.toLowerCase().includes(needle),
      )
      .sort(newestFirst)
    const start = cursor === undefined ? 0 : Number(cursor)
    const items = matching.slice(start, start + limit)
    const next = start + limit
    return {
      month,
      summary: summary(matching),
      items: items.map((transaction) => ({ ...transaction })),
      ...(next < matching.length && { nextCursor: String(next) }),
    }
  }

  /**
   * `GET /v1/reports/spending`: the expenses and incomes from `from` to `to`, as they are now. A
   * reversed version counts for nothing and a correction counts on its own day, as the real
   * report's sum of postings comes out; transfers count for nothing either.
   */
  function report({
    from = '',
    to = '',
    groupBy,
  }: ReportQuery): SpendingReport {
    if (to < from) {
      throw new Refused(400, 'invalid_period')
    }
    const counted = versions.filter(
      (transaction) =>
        !transaction.reversed &&
        transaction.type !== 'TRANSFER' &&
        transaction.occurredOn >= from &&
        transaction.occurredOn <= to,
    )
    const totals = summary(counted)
    const income = totals.income
    const spending = totals.spending
    if (groupBy === 'category') {
      const spent = new Map<string, number>()
      for (const transaction of counted) {
        if (transaction.type === 'EXPENSE') {
          const id = transaction.categoryId!
          spent.set(id, (spent.get(id) ?? 0) + transaction.amount.amountMinor)
        }
      }
      // Largest first; on a tie, the category created first, as the API orders them.
      const order = (id: string) =>
        categories.findIndex((category) => category.id === id)
      const byCategory: CategorySpending[] = [...spent]
        .sort(([a, x], [b, y]) => y - x || order(a) - order(b))
        .map(([categoryId, amountMinor]) => {
          const { key, name, icon } = categories.find(
            (category) => category.id === categoryId,
          )!
          return {
            categoryId,
            ...(key !== undefined && { key }),
            ...(name !== undefined && { name }),
            icon,
            spending: { amountMinor, currency: 'EUR' },
          }
        })
      return { income, spending, categories: byCategory }
    }
    const months: MonthTotals[] = []
    for (
      let month = from.slice(0, 7);
      month <= to.slice(0, 7);
      month = addMonths(month, 1)
    ) {
      const { income, spending } = summary(
        counted.filter((transaction) =>
          transaction.occurredOn.startsWith(month),
        ),
      )
      months.push({ month, income, spending })
    }
    return { income, spending, months }
  }

  /**
   * `GET /v1/reports/income-allocation`: the report's income and spending, and how much the
   * investment and savings accounts changed from `from` to `to`, opening balances aside as the
   * seeds have none; saved is the rest, as the real one works it out.
   */
  function allocation({ from = '', to = '' }: ReportQuery): IncomeAllocation {
    const { income, spending } = report({ from, to, groupBy: 'category' })
    const changeOf = (type: Account['type']) => {
      const ids = new Set(
        accounts
          .filter((account) => account.type === type)
          .map((account) => account.id),
      )
      const change = versions
        .filter(
          ({ reversed, occurredOn }) =>
            !reversed && occurredOn >= from && occurredOn <= to,
        )
        .flatMap(postings)
        .filter(({ accountId }) => ids.has(accountId))
        .reduce((sum, { amount }) => sum + amount.amountMinor, 0)
      return { amountMinor: change, currency: 'EUR' }
    }
    const invested = changeOf('INVESTMENT')
    return {
      income,
      spending,
      invested,
      saved: {
        amountMinor:
          income.amountMinor - spending.amountMinor - invested.amountMinor,
        currency: 'EUR',
      },
      savingsAccounts: changeOf('SAVINGS'),
    }
  }

  return {
    versions,
    /** The version in effect of each transaction, newest first. */
    inEffect: () =>
      versions.filter(({ reversed }) => !reversed).sort(newestFirst),
    postings,
    move,
    detail,
    check,
    record,
    post,
    reverse,
    correct,
    changeAccount,
    list,
    report,
    allocation,
  }
}

/** The last recorded first within a day, as the API lists them. */
function newestFirst(a: Transaction, b: Transaction) {
  return b.occurredOn.localeCompare(a.occurredOn) || b.id.localeCompare(a.id)
}

export function add(money: Money, amountMinor: number): Money {
  return { ...money, amountMinor: money.amountMinor + amountMinor }
}

function summary(transactions: Transaction[]): MonthSummary {
  const sum = (type: Transaction['type']) =>
    transactions
      .filter((transaction) => transaction.type === type)
      .reduce((total, transaction) => total + transaction.amount.amountMinor, 0)
  const income = sum('INCOME')
  const spending = sum('EXPENSE')
  return {
    count: transactions.length,
    income: { amountMinor: income, currency: 'EUR' },
    spending: { amountMinor: spending, currency: 'EUR' },
    net: { amountMinor: income - spending, currency: 'EUR' },
  }
}
