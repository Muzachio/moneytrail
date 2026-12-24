import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'
import { useMoneyMutation } from './moneyMutation'
import { dataOrThrow } from './problem'
import type { components } from './schema'
import { useRefetchAfterMoneyMoved } from './transactions'

export type RecurringRule = components['schemas']['RecurringRule']
export type NewRecurringRule = components['schemas']['NewRecurringRule']
export type RecurringRuleUpdate = components['schemas']['RecurringRuleUpdate']
export type RecurringFrequency = components['schemas']['RecurringFrequency']

/** The list and each rule: a change of one changes the list too. */
export const recurringRulesKey = ['recurring-rules'] as const

export function recurringRuleKey(id: string) {
  return [...recurringRulesKey, id] as const
}

/** Every rule of the person's, active, paused or ended, in the order they were made. */
export function useRecurringRules() {
  return useQuery({
    queryKey: [...recurringRulesKey, 'list'],
    queryFn: async () =>
      dataOrThrow(await api.GET('/v1/recurring-rules')).items,
  })
}

/** A rule, for the detail of a transaction it recorded (its `origin.sourceId`). */
export function useRecurringRule(id: string) {
  return useQuery({
    queryKey: recurringRuleKey(id),
    queryFn: async () =>
      dataOrThrow(
        await api.GET('/v1/recurring-rules/{id}', { params: { path: { id } } }),
      ),
  })
}

/**
 * Saving or changing a rule can record transactions at once, those already due: the money lists
 * are fetched again with the rules.
 */
function useRefetchAfterRuleSaved() {
  const queryClient = useQueryClient()
  const refetchMoney = useRefetchAfterMoneyMoved()
  return () =>
    Promise.all([
      refetchMoney(),
      queryClient.invalidateQueries({ queryKey: recurringRulesKey }),
    ])
}

/**
 * Makes a rule (`POST /v1/recurring-rules`), which records the occurrences already due in the same
 * request, so it takes `idempotencyKey` on every attempt: the dialog keeps one while it is open.
 */
export function useCreateRecurringRule(idempotencyKey: string) {
  const refetch = useRefetchAfterRuleSaved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (rule: NewRecurringRule, key: string) =>
      dataOrThrow(
        await api.POST('/v1/recurring-rules', {
          params: { header: { 'Idempotency-Key': key } },
          body: rule,
        }),
      ),
    onSuccess: refetch,
  })
}

/**
 * Changes a rule, or pauses, resumes or ends it (`PATCH /v1/recurring-rules/{id}`). Resuming it on
 * one of its days records that day's transaction, so it takes an Idempotency-Key too: the dialog's
 * for an edit, or one per change for the Recurring tab's menu (`useMoneyMutation`).
 */
export function useUpdateRecurringRule(idempotencyKey?: string) {
  const queryClient = useQueryClient()
  const refetch = useRefetchAfterRuleSaved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (
      { id, update }: { id: string; update: RecurringRuleUpdate },
      key: string,
    ) =>
      dataOrThrow(
        await api.PATCH('/v1/recurring-rules/{id}', {
          params: { path: { id }, header: { 'Idempotency-Key': key } },
          body: update,
        }),
      ),
    onSuccess: async (rule) => {
      queryClient.setQueryData(recurringRuleKey(rule.id), rule)
      await refetch()
    },
  })
}
