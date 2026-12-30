import type { Budget } from '@/api/budgets'
import { CURRENCY } from '@/lib/accounts'
import { type Day, lastDayOf, monthOf } from '@/lib/dates'
import { sumMoney } from '@/lib/money'

/**
 * How far a month's spending got: `near` from 80% of the limit, where the first alert is sent
 * (ADR-0020), `reached` with nothing left, `over` past it.
 */
export type BudgetLevel = 'under' | 'near' | 'reached' | 'over'

/** What a budget has used, or all of them together. */
type Used = Pick<Budget, 'spent' | 'limit'>

/** Compared in whole numbers, as the alerts are, never by the percentage the page rounds. */
export function budgetLevel({ spent, limit }: Used): BudgetLevel {
  if (spent.amountMinor >= limit.amountMinor) {
    return spent.amountMinor > limit.amountMinor ? 'over' : 'reached'
  }
  return BigInt(spent.amountMinor) * 100n >= BigInt(limit.amountMinor) * 80n
    ? 'near'
    : 'under'
}

/** The ones that used most of their limit first; on a tie, in the API's order. */
export function mostUsedFirst(budgets: Budget[]): Budget[] {
  return [...budgets].sort((a, b) => {
    // b.spent / b.limit against a.spent / a.limit, multiplied out: no division, nothing rounded.
    const difference =
      BigInt(b.spent.amountMinor) * BigInt(a.limit.amountMinor) -
      BigInt(a.spent.amountMinor) * BigInt(b.limit.amountMinor)
    return difference > 0n ? 1 : difference < 0n ? -1 : 0
  })
}

/** All the budgets together, and how many are at each level. */
export function budgetTotals(budgets: Budget[]) {
  const count = (level: BudgetLevel) =>
    budgets.filter((budget) => budgetLevel(budget) === level).length
  return {
    spent: sumMoney(
      CURRENCY,
      budgets.map(({ spent }) => spent),
    ),
    limit: sumMoney(
      CURRENCY,
      budgets.map(({ limit }) => limit),
    ),
    over: count('over'),
    reached: count('reached'),
    near: count('near'),
  }
}

/** The days left of the month of `today`, today included: 1 on its last day. */
export function daysToGo(today: Day): number {
  return Number(lastDayOf(monthOf(today)).slice(8)) - Number(today.slice(8)) + 1
}
