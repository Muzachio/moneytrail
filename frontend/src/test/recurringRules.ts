import type { TestRule } from '@/demo/api/fakeRecurring'
import { euros, testAccount, testId } from './mockApi'
import { october } from './october'

/** An invented rule: a monthly expense, recording, unless `overrides` say otherwise. */
export function testRule(
  overrides: Partial<TestRule> &
    Pick<TestRule, 'description' | 'startsOn' | 'nextOn'>,
): TestRule {
  return {
    id: testId(),
    type: 'EXPENSE',
    amount: euros(1000),
    frequency: 'MONTHLY',
    createdAt: `${overrides.startsOn}T10:00:00Z`,
    ...overrides,
  }
}

/**
 * The design canvas' recurring rules on its October 2026 (`october()`, "today" Sunday 25 October):
 * five that record, one the app paused when its account was archived, and one that has ended. The
 * salary rule recorded October's salary.
 */
export function octoberRules() {
  const data = october()
  const { category, checking, emergency, card } = data
  const oldCard = testAccount({
    name: 'Old debit card',
    archived: true,
    archivedAt: '2026-09-30T18:00:00Z',
  })
  const rent = testRule({
    description: 'Rent',
    amount: euros(65000),
    categoryId: category('housing').id,
    accountId: checking.id,
    startsOn: '2026-01-01',
    nextOn: '2026-11-01',
  })
  const salary = testRule({
    type: 'INCOME',
    description: 'Salary',
    amount: euros(185000),
    categoryId: category('salary').id,
    accountId: checking.id,
    startsOn: '2026-01-01',
    nextOn: '2026-11-01',
  })
  const savings = testRule({
    type: 'TRANSFER',
    description: 'Monthly savings',
    amount: euros(20000),
    fromAccountId: checking.id,
    toAccountId: emergency.id,
    startsOn: '2026-02-26',
    nextOn: '2026-10-26',
  })
  const streaming = testRule({
    description: 'Streaming',
    amount: euros(1399),
    categoryId: category('leisure').id,
    accountId: card.id,
    startsOn: '2026-03-12',
    nextOn: '2026-11-12',
  })
  const insurance = testRule({
    description: 'Car insurance',
    amount: euros(31240),
    frequency: 'YEARLY',
    categoryId: category('transport').id,
    accountId: checking.id,
    startsOn: '2026-03-14',
    nextOn: '2027-03-14',
  })
  const gym = testRule({
    description: 'Gym',
    amount: euros(3990),
    categoryId: category('health').id,
    accountId: oldCard.id,
    startsOn: '2026-02-03',
    nextOn: '2026-10-03',
    pause: { at: '2026-10-03T10:00:00Z', reason: 'account_archived' },
  })
  const phone = testRule({
    description: 'Phone plan',
    amount: euros(1999),
    categoryId: category('bills').id,
    accountId: checking.id,
    startsOn: '2026-01-08',
    endsOn: '2026-09-30',
    nextOn: '2026-10-08',
  })
  const transactions = data.transactions.map((transaction) =>
    transaction.description === 'Salary'
      ? {
          ...transaction,
          origin: { kind: 'RECURRING_RULE' as const, sourceId: salary.id },
        }
      : transaction,
  )
  return {
    ...data,
    accounts: [...data.accounts, oldCard],
    transactions,
    oldCard,
    recurringRules: [rent, salary, savings, streaming, insurance, gym, phone],
    rent,
    salary,
    savings,
    streaming,
    insurance,
    gym,
    phone,
  }
}
