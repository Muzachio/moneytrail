import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query'
import { ApiError } from './problem'
import { currentUserKey } from './session'

const isSessionOver = (error: unknown) =>
  error instanceof ApiError && error.status === 401

/**
 * The app's query cache. A 401 from any request means the session ended (30 minutes without use),
 * so the signed-in user is asked for again: that answers `null` and the app shows the sign-in page
 * instead of an error on the page.
 */
export function createQueryClient(): QueryClient {
  const checkSession = (error: unknown) => {
    if (isSessionOver(error)) {
      void queryClient.invalidateQueries(
        { queryKey: currentUserKey },
        { cancelRefetch: false },
      )
    }
  }
  const queryClient = new QueryClient({
    queryCache: new QueryCache({ onError: checkSession }),
    mutationCache: new MutationCache({ onError: checkSession }),
    defaultOptions: {
      queries: {
        // TanStack Query's own three retries, except that a session that ended stays ended.
        retry: (failures, error) => !isSessionOver(error) && failures < 3,
      },
    },
  })
  return queryClient
}
