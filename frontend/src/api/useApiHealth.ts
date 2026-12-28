import { useQuery, useQueryClient, type Query } from '@tanstack/react-query'
import { useEffect } from 'react'
import { api } from './client'
import { deployRetries } from './deployRetries'
import { ApiError } from './problem'

export type ApiHealth = 'checking' | 'online' | 'offline'

/**
 * Whether the API answers, checked every 30 seconds. After each good answer, what the open page
 * could not load because the API was away is loaded again, so nobody has to reload the app.
 */
export function useApiHealth(): ApiHealth {
  const queryClient = useQueryClient()
  const { data, dataUpdatedAt, errorUpdatedAt, failureCount } = useQuery({
    queryKey: ['health'],
    queryFn: async () => {
      const { data } = await api.GET('/v1/health')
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
        { type: 'active', predicate: failedWithoutAnAnswer },
        { cancelRefetch: false },
      )
    }
  }, [queryClient, dataUpdatedAt])

  // The times, not the query's status: a new check after giving up would go back to "pending", and
  // the badge would swing between offline and checking for as long as the API is away.
  if (errorUpdatedAt > dataUpdatedAt) {
    return 'offline'
  }
  return data?.status === 'UP' && failureCount === 0 ? 'online' : 'checking'
}

/** A refusal (4xx) is the API's answer and stays; no answer, or a 5xx, may be over by now. */
function failedWithoutAnAnswer({ state: { status, error } }: Query): boolean {
  return (
    status === 'error' && !(error instanceof ApiError && error.status < 500)
  )
}
