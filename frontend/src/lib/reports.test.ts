import { describe, expect, it } from 'vitest'
import {
  axisTicks,
  incomeLessSpending,
  incomeSplit,
  monthPeriod,
  shareOfIncome,
  trendPeriod,
} from './reports'

const euros = (amountMinor: number) => ({ amountMinor, currency: 'EUR' })

describe('monthPeriod', () => {
  it('runs from the first day of the current month to today', () => {
    expect(monthPeriod('2026-10', '2026-10-25')).toEqual({
      from: '2026-10-01',
      to: '2026-10-25',
    })
  })

  it('covers the whole of a month that is over', () => {
    expect(monthPeriod('2026-09', '2026-10-25')).toEqual({
      from: '2026-09-01',
      to: '2026-09-30',
    })
    expect(monthPeriod('2028-02', '2028-03-01')).toEqual({
      from: '2028-02-01',
      to: '2028-02-29',
    })
  })
})

describe('trendPeriod', () => {
  it('takes the six months that end with the month, across New Year too', () => {
    expect(trendPeriod('2026-10', '2026-10-25')).toEqual({
      from: '2026-05-01',
      to: '2026-10-25',
    })
    expect(trendPeriod('2027-02', '2027-03-10')).toEqual({
      from: '2026-09-01',
      to: '2027-02-28',
    })
  })
})

describe('incomeLessSpending', () => {
  it('is what was kept, below zero when more went out', () => {
    expect(
      incomeLessSpending({ income: euros(187499), spending: euros(159980) }),
    ).toEqual(euros(27519))
    expect(
      incomeLessSpending({ income: euros(0), spending: euros(2100) }),
    ).toEqual(euros(-2100))
  })
})

describe('shareOfIncome', () => {
  it('is a whole percentage of the income, negative when the part is', () => {
    expect(shareOfIncome(euros(5000), euros(20000))).toBe(25)
    expect(shareOfIncome(euros(-5000), euros(20000))).toBe(-25)
    expect(shareOfIncome(euros(26000), euros(20000))).toBe(130)
  })

  it('is left out past twice the income, and without income', () => {
    expect(shareOfIncome(euros(40000), euros(20000))).toBe(200)
    expect(shareOfIncome(euros(40200), euros(20000))).toBeUndefined()
    expect(shareOfIncome(euros(-40000), euros(20000))).toBe(-200)
    expect(shareOfIncome(euros(-40200), euros(20000))).toBeUndefined()
    expect(shareOfIncome(euros(5000), euros(0))).toBeUndefined()
  })
})

describe('incomeSplit', () => {
  /** The split of an allocation whose parts add up to the income, as the API's do. */
  function split(
    income: number,
    spending: number,
    invested: number,
    savingsAccounts: number,
  ) {
    const result = incomeSplit({
      income: euros(income),
      spending: euros(spending),
      invested: euros(invested),
      saved: euros(income - spending - invested),
      savingsAccounts: euros(savingsAccounts),
    })
    // Whatever moved, the parts add up to the income and what came from savings.
    const total = result.parts.reduce(
      (sum, part) => sum + part.amount.amountMinor,
      0,
    )
    expect(total).toBe(income + (result.savingsToInvestments?.amountMinor ?? 0))
    return {
      parts: result.parts.map(({ key, amount, share }) => [
        key,
        amount.amountMinor,
        share,
      ]),
      bar: result.bar.map(({ key, amount }) => [key, amount.amountMinor]),
      savingsToInvestments: result.savingsToInvestments?.amountMinor,
      savingsAccounts: result.savingsAccounts?.amountMinor,
    }
  }

  it('gives each part its share when nothing moved between savings and investments', () => {
    expect(split(200000, 100000, 50000, 20000)).toEqual({
      parts: [
        ['spent', 100000, 50],
        ['invested', 50000, 25],
        ['saved', 50000, 25],
      ],
      bar: [
        ['spent', 100000],
        ['invested', 50000],
        ['saved', 50000],
      ],
      savingsToInvestments: undefined,
      savingsAccounts: 20000,
    })
  })

  it('does not count savings moved into investments as negative saving', () => {
    expect(split(8000, 50000, 300000, -300000)).toEqual({
      parts: [
        ['spent', 50000, undefined],
        ['invested', 300000, undefined],
        ['saved', -42000, undefined],
      ],
      bar: [['spent', 50000]],
      savingsToInvestments: 300000,
      savingsAccounts: undefined,
    })
  })

  it('draws only the part of what was invested that came out of the income', () => {
    expect(split(200000, 100000, 80000, -50000)).toEqual({
      parts: [
        ['spent', 100000, 50],
        ['invested', 80000, undefined],
        ['saved', 70000, 35],
      ],
      bar: [
        ['spent', 100000],
        ['invested', 30000],
        ['saved', 70000],
      ],
      savingsToInvestments: 50000,
      savingsAccounts: undefined,
    })
  })

  it('keeps under saved what was taken from savings for something else', () => {
    const { savingsToInvestments, savingsAccounts } = split(
      200000,
      100000,
      50000,
      -80000,
    )
    expect(savingsToInvestments).toBe(50000)
    expect(savingsAccounts).toBe(-30000)
  })

  it('does not count investments moved into savings as saving', () => {
    expect(split(200000, 100000, -60000, 75000)).toEqual({
      parts: [
        ['spent', 100000, 50],
        ['invested', -60000, undefined],
        ['saved', 100000, 50],
      ],
      bar: [
        ['spent', 100000],
        ['saved', 100000],
      ],
      savingsToInvestments: -60000,
      savingsAccounts: 15000,
    })
  })
})

describe('axisTicks', () => {
  it('gives zero and three round steps of whole euros that reach the largest amount', () => {
    // The design canvas' six months: up to €2,775.00.
    expect(axisTicks(277500)).toEqual([0, 100000, 200000, 300000])
    expect(axisTicks(300000)).toEqual([0, 100000, 200000, 300000])
    expect(axisTicks(300001)).toEqual([0, 200000, 400000, 600000])
    expect(axisTicks(120000)).toEqual([0, 50000, 100000, 150000])
    expect(axisTicks(1499)).toEqual([0, 500, 1000, 1500])
  })

  it('still has an axis when nothing moved', () => {
    expect(axisTicks(0)).toEqual([0, 100, 200, 300])
  })

  it('steps in whole units of the currency', () => {
    // A currency without decimals, as the yen: its minor unit is the whole one.
    expect(axisTicks(7, 1)).toEqual([0, 5, 10, 15])
  })
})
