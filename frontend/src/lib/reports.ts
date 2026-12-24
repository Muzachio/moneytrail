import { CURRENCY } from '@/lib/accounts'
import {
  addMonths,
  type Day,
  firstDayOf,
  lastDayOf,
  type Month,
} from '@/lib/dates'
import { type Money, percentOf, sumMoney } from '@/lib/money'

/** How many months the summary's trend shows, the month in view included. */
export const TREND_MONTHS = 6

export type Period = { from: Day; to: Day }

/**
 * The days of `month` that the summary sums up: the whole month once it is over, and the current
 * one up to `today`, so its totals read "1–25 October" and say what happened so far.
 */
export function monthPeriod(month: Month, today: Day): Period {
  const last = lastDayOf(month)
  return { from: firstDayOf(month), to: last < today ? last : today }
}

/** What was kept: income less spending, negative when more went out than came in. */
export function incomeLessSpending({
  income,
  spending,
}: {
  income: Money
  spending: Money
}): Money {
  return sumMoney(CURRENCY, [
    income,
    { ...spending, amountMinor: -spending.amountMinor },
  ])
}

/**
 * The ticks of an axis of amounts up to `max` minor units: zero and three equal steps of 1, 2 or 5
 * times a power of ten of whole units (`unit` minor units each), the smallest that reaches `max`.
 * Up to €2,775.00 they are €0, €1K, €2K and €3K, as in the design canvas.
 *
 * Worked out here rather than by the chart, whose "nice" steps are nice in cents (€0, €950,
 * €1,900): whole numbers throughout, no floats.
 */
export function axisTicks(max: number, unit = 100): number[] {
  for (let power = unit; ; power *= 10) {
    for (const multiple of [1, 2, 5]) {
      const step = multiple * power
      if (step * 3 >= max) {
        return [0, step, step * 2, step * 3]
      }
    }
  }
}

/**
 * The largest share of the income worth writing, as a whole percentage. Up to twice the income a
 * share says how far over it something went; past that, mostly early in a month before the salary
 * arrives, it is only a long number (#165).
 */
const MAX_SHARE = 200

/**
 * The share of the income `part` took, a whole percentage, negative when the part is; undefined
 * without income to share, or when it is too far from the income to say anything.
 */
export function shareOfIncome(part: Money, income: Money): number | undefined {
  const share = percentOf(
    { ...part, amountMinor: Math.abs(part.amountMinor) },
    income,
  )
  if (share === undefined || share > MAX_SHARE) {
    return undefined
  }
  return part.amountMinor < 0 ? -share : share
}

/** One part of where the income went (#125). */
export type SplitPart = {
  key: 'spent' | 'invested' | 'saved'
  amount: Money
  /**
   * Below zero: money taken out of the investments, or saved negative because more was spent or
   * invested than came in.
   */
  negative: boolean
  /** The part's share of the month's income, as `shareOfIncome` gives it. */
  share: number | undefined
}

export type IncomeSplit = {
  /** Spent and saved always, and invested between them when it is not zero. */
  parts: SplitPart[]
  /** What the bar draws: the parts of the income above zero, each as wide as its amount. */
  bar: Pick<SplitPart, 'key' | 'amount'>[]
  /**
   * What moved from the savings accounts to the investment ones, for the detail line under
   * invested; negative the other way round, undefined when nothing did.
   */
  savingsToInvestments: Money | undefined
  /**
   * The savings accounts' part of what was saved, for the detail line under it; negative when
   * money was taken out of them, undefined when they did not change. What moved to or from the
   * investments is not in it.
   */
  savingsAccounts: Money | undefined
}

/**
 * How much of the period's changes only moved between savings and investments: the smaller of what
 * one side gained and the other lost, positive into investments. It comes from the totals rather
 * than from the transfers, so money that went through the checking account on the way counts too.
 */
function movedToInvestments(invested: number, savingsAccounts: number) {
  if (invested > 0 && savingsAccounts < 0) {
    return Math.min(invested, -savingsAccounts)
  }
  if (invested < 0 && savingsAccounts > 0) {
    return Math.max(invested, -savingsAccounts)
  }
  return 0
}

/**
 * The summary's split of the month's income from the API's allocation, whose three parts add up
 * to the income.
 *
 * Money that only moved between savings and investments was neither earned nor saved this month,
 * so it is taken out of saved (#165). Invested keeps its whole amount, and `savingsToInvestments`
 * says how much of it did not come from the income: spent, invested and saved add up to the income
 * plus that. An invested amount like that has no share of the income, and the bar draws only the
 * rest of it.
 */
export function incomeSplit({
  income,
  spending,
  invested,
  saved,
  savingsAccounts,
}: {
  income: Money
  spending: Money
  invested: Money
  saved: Money
  savingsAccounts: Money
}): IncomeSplit {
  const moved = movedToInvestments(
    invested.amountMinor,
    savingsAccounts.amountMinor,
  )
  const plus = (money: Money, minor: number): Money => ({
    ...money,
    amountMinor: money.amountMinor + minor,
  })
  const part = (key: SplitPart['key'], amount: Money): SplitPart => ({
    key,
    amount,
    negative: amount.amountMinor < 0,
    share: shareOfIncome(amount, income),
  })

  const spentPart = part('spent', spending)
  const investedPart = part('invested', invested)
  const savedPart = part('saved', plus(saved, moved))
  const savingsLeft = plus(savingsAccounts, moved)
  return {
    parts: [
      spentPart,
      ...(invested.amountMinor === 0
        ? []
        : [moved === 0 ? investedPart : { ...investedPart, share: undefined }]),
      savedPart,
    ],
    bar: [
      spentPart,
      { key: 'invested' as const, amount: plus(invested, -moved) },
      savedPart,
    ]
      .filter(({ amount }) => amount.amountMinor > 0)
      .map(({ key, amount }) => ({ key, amount })),
    savingsToInvestments:
      moved === 0 ? undefined : { ...invested, amountMinor: moved },
    savingsAccounts: savingsLeft.amountMinor === 0 ? undefined : savingsLeft,
  }
}

/** The six months that end with `month`, the last of them only up to `today`. */
export function trendPeriod(month: Month, today: Day): Period {
  return {
    from: firstDayOf(addMonths(month, 1 - TREND_MONTHS)),
    to: monthPeriod(month, today).to,
  }
}
