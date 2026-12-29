import { QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { createQueryClient } from '@/api/queryClient'
import { routes } from '@/routes'

/**
 * Renders the real routes at `path`, with a fresh query cache per test. Returns the router too, to
 * check where the app went, the fragment of the address included.
 */
export function renderApp(path = '/', { retries = false } = {}) {
  const queryClient = createQueryClient()
  if (!retries) {
    // A test that makes a request fail sees the error at once.
    queryClient.setDefaultOptions({ queries: { retry: false } })
  }
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  return {
    ...render(
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    ),
    router,
  }
}
