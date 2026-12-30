import type { Budget } from '@/api/budgets'
import type { Category } from '@/api/categories'
import {
  apiToday,
  firstDayOf,
  lastDayOf,
  type Month,
  monthOf,
} from '@/lib/dates'
import type { Money } from '@/lib/money'
import { type fakeTransactions, Refused } from './fakeTransactions'

/** A limit as the fake keeps it, as the API's table does: from `month` on, or none from then on. */
export type TestBudget = {
  categoryId: string
  month: Month
  limit: Money | null
}

/**
 * The budgets of the in-memory API (#144), with the rules of the real one that the pages rely on: a
 * change counts from the current month on and earlier months keep the limit they had, and only an
 * expense category that is not archived gets one.
 */
export function fakeBudgets(
  ledger: Pick<ReturnType<typeof fakeTransactions>, 'report'>,
  categories: Category[],
  seed: TestBudget[],
) {
  const limits = seed.map((limit) => ({ ...limit }))

  /** The limit `categoryId` has in `month`: the last one set by then. */
  const limitIn = (categoryId: string, month: Month) =>
    limits
      .filter(
        (limit) => limit.categoryId === categoryId && limit.month <= month,
      )
      .sort((a, b) => b.month.localeCompare(a.month))[0]?.limit

  function list(month: Month): { month: Month; items: Budget[] } {
    const spending = ledger.report({
      from: firstDayOf(month),
      to: lastDayOf(month),
      groupBy: 'category',
    }).categories
    const items = categories.flatMap(({ id, key, name, icon }) => {
      const limit = limitIn(id, month)
      if (!limit) {
        return []
      }
      const spent = spending?.find(({ categoryId }) => categoryId === id)
        ?.spending ?? { ...limit, amountMinor: 0 }
      return {
        categoryId: id,
        ...(key !== undefined && { key }),
        ...(name !== undefined && { name }),
        icon,
        limit,
        spent,
        left: { ...limit, amountMinor: limit.amountMinor - spent.amountMinor },
      }
    })
    return { month, items }
  }

  function categoryOf(categoryId: string) {
    const category = categories.find(({ id }) => id === categoryId)
    if (category === undefined) {
      throw new Refused(404, 'category_not_found')
    }
    return category
  }

  function change(categoryId: string, limit: Money | null) {
    const month = monthOf(apiToday())
    const already = limits.find(
      (limit) => limit.categoryId === categoryId && limit.month === month,
    )
    if (already) {
      already.limit = limit
    } else {
      limits.push({ categoryId, month, limit })
    }
    return month
  }

  return {
    limits,
    list,
    set(categoryId: string, limit: Money): Budget {
      const { kind, archived } = categoryOf(categoryId)
      if (kind !== 'EXPENSE') {
        throw new Refused(422, 'category_kind_mismatch')
      }
      if (archived) {
        throw new Refused(422, 'category_archived')
      }
      const { items } = list(change(categoryId, limit))
      return items.find((budget) => budget.categoryId === categoryId)!
    },
    remove(categoryId: string) {
      categoryOf(categoryId)
      change(categoryId, null)
    },
  }
}
