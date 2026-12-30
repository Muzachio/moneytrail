import { describe, expect, it } from 'vitest'
import type { Budget } from '@/api/budgets'
import { euros, testId } from '@/test/mockApi'
import { budgetLevel, budgetTotals, daysToGo, mostUsedFirst } from './budgets'

function budget(spent: number, limit: number): Budget {
  return {
    categoryId: testId(),
    key: 'food',
    icon: 'utensils',
    spent: euros(spent),
    limit: euros(limit),
    left: euros(limit - spent),
  }
}

describe('budgetLevel', () => {
  it.each([
    [0, 30000, 'under'],
    // 79.996% is shown as 80%, and is not there yet: no alert was sent for it either.
    [23999, 30000, 'under'],
    [24000, 30000, 'near'],
    // 99.997%, shown as 100%.
    [29999, 30000, 'near'],
    [30000, 30000, 'reached'],
    [30001, 30000, 'over'],
    [1, 1, 'reached'],
  ])('says %i of %i is %s', (spent, limit, level) => {
    expect(budgetLevel(budget(spent, limit))).toBe(level)
  })

  it('compares the largest amounts exactly', () => {
    const limit = Number.MAX_SAFE_INTEGER
    const eightyPercent = Number((BigInt(limit) * 80n + 99n) / 100n)

    expect(budgetLevel(budget(eightyPercent - 1, limit))).toBe('under')
    expect(budgetLevel(budget(eightyPercent, limit))).toBe('near')
  })
})

describe('mostUsedFirst', () => {
  it('orders by the share of the limit used, and keeps the order of a tie', () => {
    const [half, over, alsoHalf, nothing] = [
      budget(5000, 10000),
      budget(120, 100),
      budget(1, 2),
      budget(0, 100),
    ]
    const budgets = [nothing, half, over, alsoHalf]

    expect(mostUsedFirst(budgets)).toEqual([over, half, alsoHalf, nothing])
    expect(budgets[0]).toBe(nothing)
  })
})

describe('budgetTotals', () => {
  it('adds them up and counts each level', () => {
    expect(
      budgetTotals([
        budget(12000, 10000),
        budget(5000, 5000),
        budget(4500, 5000),
        budget(4000, 5000),
        budget(0, 2000),
      ]),
    ).toEqual({
      spent: euros(25500),
      limit: euros(27000),
      over: 1,
      reached: 1,
      near: 2,
    })
  })
})

describe('daysToGo', () => {
  it.each([
    ['2026-12-27', 5],
    ['2026-12-31', 1],
    ['2027-02-01', 28],
    ['2028-02-29', 1],
  ])('counts %s and the days after it', (today, days) => {
    expect(daysToGo(today)).toBe(days)
  })
})
