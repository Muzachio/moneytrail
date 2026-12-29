import {
  notifyManager,
  useQuery,
  useQueryClient,
  type Query,
} from '@tanstack/react-query'
import { useCallback, useEffect, useState, useSyncExternalStore } from 'react'
import { api } from './client'
import { deployRetries } from './deployRetries'
import { ApiError } from './problem'

export type ApiHealth = 'checking' | 'online' | 'offline'

/** Waiting longer puts the API in doubt: it needs less than a second, or a few just after it starts. */
const ANSWER_LIMIT_MS = 5_000

/**
 * Whether the API answers, checked every 30 seconds. It is online only while the open page gets its
 * answers too: the health check needs no database, so it can pass when nothing else does. After
 * each good check, what the page could not load because the API was away is loaded again, so nobody
 * has to reload the app.
 */
export function useApiHealth(): ApiHealth {
  const queryClient = useQueryClient()
  const inDoubt = useRequestsInDoubt()
  const { data, dataUpdatedAt, errorUpdatedAt } = useQuery({
    queryKey: ['health'],
    queryFn: async () => {
      const { data } = await api.GET('/v1/health', {
        // A stuck API takes the request and stays silent. Without a limit that never fails, and the
        // last good answer stands for as long as the request waits.
        signal: AbortSignal.timeout(ANSWER_LIMIT_MS),
      })
      if (data === undefined) {
        throw new Error('The API did not answer the health check')
      }
      return data
    },
    refetchInterval: 30_000,
    ...deployRetries,
  })

  useEffect(() => {
    if (dataUpdatedAt > 0) {
      void queryClient.refetchQueries(
        { type: 'active', predicate: isFailing },
        { cancelRefetch: false },
      )
    }
  }, [queryClient, dataUpdatedAt])

  // The times, not the query's status: a new check after giving up would go back to "pending", and
  // the badge would swing between offline and checking for as long as the API is away.
  if (errorUpdatedAt > dataUpdatedAt) {
    return 'offline'
  }
  return data?.status === 'UP' && !inDoubt ? 'online' : 'checking'
}

/** Whether a request of the open page, or the health check, is failing or waits for too long. */
function useRequestsInDoubt(): boolean {
  const failing = useSomeActiveQuery(isFailing)
  const waiting = useSomeActiveQuery(isWaiting)
  const [waitedTooLong, setWaitedTooLong] = useState(false)

  useEffect(() => {
    if (!waiting) {
      return undefined
    }
    const timer = setTimeout(() => setWaitedTooLong(true), ANSWER_LIMIT_MS)
    return () => {
      clearTimeout(timer)
      setWaitedTooLong(false)
    }
  }, [waiting])

  return failing || (waiting && waitedTooLong)
}

function useSomeActiveQuery(matches: (query: Query) => boolean): boolean {
  const queryCache = useQueryClient().getQueryCache()
  const subscribe = useCallback(
    (onChange: () => void) =>
      queryCache.subscribe(notifyManager.batchCalls(onChange)),
    [queryCache],
  )
  return useSyncExternalStore(subscribe, () =>
    queryCache.findAll({ type: 'active' }).some(matches),
  )
}

/**
 * The last the app knows of it is a failure that may be over by now: no answer, or a 5xx. A refusal
 * (4xx) is the API's answer and stays.
 */
function isFailing({ state }: Query): boolean {
  const failure = state.fetchFailureReason ?? state.error
  if (failure === null) {
    // Loading it again clears the error: only the count says that it failed before.
    return state.status === 'pending' && state.errorUpdateCount > 0
  }
  return !(failure instanceof ApiError && failure.status < 500)
}

/** Nothing came back yet: it is on its way, or held back because the device has no network. */
function isWaiting({ state }: Query): boolean {
  return state.fetchStatus !== 'idle' && state.fetchFailureReason === null
}
