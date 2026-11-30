import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import { groupKey } from './groups'
import { dataOrThrow } from './problem'
import type { components } from './schema'

export type GroupCategory = components['schemas']['GroupCategory']
export type GroupCategoryLabel = components['schemas']['GroupCategoryLabel']
export type GroupCategoryUpdate = components['schemas']['GroupCategoryUpdate']
export type NewGroupCategory = components['schemas']['NewGroupCategory']

export function groupCategoriesKey(groupId: string) {
  return [...groupKey(groupId), 'categories'] as const
}

/** The group's own categories (#132), archived ones included, in the order they were created. */
export function useGroupCategories(groupId: string) {
  return useQuery({
    queryKey: groupCategoriesKey(groupId),
    queryFn: async () =>
      dataOrThrow(
        await api.GET('/v1/groups/{id}/categories', {
          params: { path: { id: groupId } },
        }),
      ).items,
  })
}

/**
 * Adds a category of the group's own. It moves no money, so it takes no Idempotency-Key: a retry of
 * a request that went through answers `group_category_name_taken`.
 */
export function useCreateGroupCategory(groupId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (category: NewGroupCategory) =>
      dataOrThrow(
        await api.POST('/v1/groups/{id}/categories', {
          params: { path: { id: groupId } },
          body: category,
        }),
      ),
    onSuccess: () =>
      queryClient.invalidateQueries({
        queryKey: groupCategoriesKey(groupId),
      }),
  })
}

/**
 * Renames one, changes its icon, archives or restores it. The group's expenses show its name and
 * icon now, so everything under the group is fetched again; the feed keeps the ones of then.
 */
export function useUpdateGroupCategory(groupId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({
      id,
      ...change
    }: GroupCategoryUpdate & { id: string }) =>
      dataOrThrow(
        await api.PATCH('/v1/groups/{id}/categories/{categoryId}', {
          params: { path: { id: groupId, categoryId: id } },
          body: change,
        }),
      ),
    onSuccess: () =>
      queryClient.invalidateQueries({ queryKey: groupKey(groupId) }),
  })
}
