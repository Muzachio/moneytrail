import { euros } from '@/demo/api/inMemoryApi'
import { october } from './october'

/**
 * October with four budgets, set in September: food €14.42 over its limit, transport at it, leisure
 * past 80% of it, and nothing spent on health.
 */
export function octoberBudgets() {
  const data = october()
  const budget = (key: string, cents: number) => ({
    categoryId: data.category(key).id,
    month: '2026-09',
    limit: euros(cents),
  })
  return {
    ...data,
    budgets: [
      budget('food', 8000),
      budget('transport', 4000),
      budget('leisure', 1800),
      budget('health', 5000),
    ],
  }
}
