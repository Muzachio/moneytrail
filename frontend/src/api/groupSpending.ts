import { keepPreviousData, useQuery } from '@tanstack/react-query'
import type { Month } from '@/lib/dates'
import { api } from './client'
import { groupKey } from './groups'
import { dataOrThrow } from './problem'
import type { components } from './schema'

export type GroupSpendingReport = components['schemas']['GroupSpendingReport']
export type GroupCategorySpending =
  components['schemas']['GroupCategorySpending']
export type GroupMonthSpending = components['schemas']['GroupMonthSpending']

/**
 * What a group spent in `month`, or since it began when `month` is `null`, by category, and since it
 * began also by month (#133). Under the group's key, so recording, editing or reversing an expense,
 * which refreshes the group, refreshes this too. While another month loads, the previous one stays
 * on screen.
 */
export function useGroupSpending(groupId: string, month: Month | null) {
  return useQuery({
    queryKey: [...groupKey(groupId), 'spending', month ?? 'all'],
    queryFn: async () => {
      const query = month === null ? {} : { month }
      const [byCategory, byMonth] = await Promise.all([
        api
          .GET('/v1/groups/{id}/spending', {
            params: {
              path: { id: groupId },
              query: { ...query, groupBy: 'category' },
            },
          })
          .then(dataOrThrow),
        month === null
          ? api
              .GET('/v1/groups/{id}/spending', {
                params: { path: { id: groupId }, query: { groupBy: 'month' } },
              })
              .then(dataOrThrow)
          : undefined,
      ])
      return {
        month,
        spending: byCategory.spending,
        myShare: byCategory.myShare,
        categories: byCategory.categories ?? [],
        months: byMonth?.months ?? [],
      }
    },
    placeholderData: keepPreviousData,
  })
}
