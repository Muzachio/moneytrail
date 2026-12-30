import {
  keepPreviousData,
  useMutation,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { firstDayOf, lastDayOf, type Month } from '@/lib/dates'
import type { Money } from '@/lib/money'
import { api } from './client'
import { dataOrThrow } from './problem'
import { reportsKey, spendingReport } from './reports'
import type { components } from './schema'

export type Budget = components['schemas']['Budget']

/**
 * The budgets of `month`, and what each category took in the whole of it, for the ones without a
 * budget. Among the reports, since whatever changes the spending changes both.
 */
export function useMonthBudgets(month: Month) {
  return useQuery({
    queryKey: [...reportsKey, 'budgets', month],
    queryFn: async () => {
      const [budgets, report] = await Promise.all([
        api
          .GET('/v1/budgets', { params: { query: { month } } })
          .then(dataOrThrow),
        spendingReport({
          from: firstDayOf(month),
          to: lastDayOf(month),
          groupBy: 'category',
        }),
      ])
      return {
        month,
        budgets: budgets.items,
        categories: report.categories ?? [],
      }
    },
    placeholderData: keepPreviousData,
  })
}

/** The page and the Summary show the change. Waited for, so they have it when the dialog closes. */
function useRefetchBudgets() {
  const queryClient = useQueryClient()
  return () => queryClient.invalidateQueries({ queryKey: reportsKey })
}

/**
 * Sets or changes a category's monthly limit, from this month on. It moves no money and a retry
 * leaves the same limit, so it takes no Idempotency-Key.
 */
export function useSetBudget() {
  const refetch = useRefetchBudgets()
  return useMutation({
    mutationFn: async ({
      categoryId,
      limit,
    }: {
      categoryId: string
      limit: Money
    }) =>
      dataOrThrow(
        await api.PUT('/v1/budgets/{categoryId}', {
          params: { path: { categoryId } },
          body: { limit },
        }),
      ),
    onSuccess: refetch,
  })
}

/** Leaves a category without a limit from this month on. */
export function useRemoveBudget() {
  const refetch = useRefetchBudgets()
  return useMutation({
    mutationFn: async (categoryId: string) => {
      const { error, response } = await api.DELETE('/v1/budgets/{categoryId}', {
        params: { path: { categoryId } },
      })
      if (!response.ok) {
        dataOrThrow({ error, response })
      }
    },
    onSuccess: refetch,
  })
}
