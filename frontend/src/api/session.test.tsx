import { act, fireEvent, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import { mockApi } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'
import { ApiError } from './problem'
import { createQueryClient } from './queryClient'

const signInLink = () => screen.findByRole('link', { name: /Google/ })

type FakeGet = (path: string, init: unknown) => Promise<unknown>

describe('a session that ends while the app is open', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('leads to the sign-in page when a page asks for something', async () => {
    const { get } = mockApi()
    renderApp()
    await screen.findByRole('button', { name: 'Your account' })
    const signedOut = mockApi({
      user: null,
    }).get.getMockImplementation() as unknown as FakeGet
    get.mockImplementation(((path: string, init: unknown) =>
      path === '/v1/me' || path === '/v1/health'
        ? signedOut(path, init)
        : Promise.resolve({
            error: { code: 'unauthenticated' },
            response: new Response(null, { status: 401 }),
          })) as unknown as typeof api.GET)

    fireEvent.click(screen.getByRole('link', { name: 'Accounts' }))

    expect(await signInLink()).toBeInTheDocument()
  })

  it('leads to the sign-in page when saving something', async () => {
    const queryClient = createQueryClient()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const mutation = queryClient.getMutationCache().build(queryClient, {
      mutationFn: () => Promise.reject(new ApiError(401, undefined)),
    })

    await act(() => mutation.execute(undefined).catch(() => undefined))

    expect(invalidate).toHaveBeenCalledWith(
      { queryKey: ['current-user'] },
      { cancelRefetch: false },
    )
  })

  it('is not asked about again, unlike a request that got no answer', () => {
    const retry = createQueryClient().getDefaultOptions().queries?.retry as (
      failures: number,
      error: Error,
    ) => boolean

    expect(retry(0, new ApiError(401, undefined))).toBe(false)
    expect(retry(2, new TypeError('Failed to fetch'))).toBe(true)
    expect(retry(3, new TypeError('Failed to fetch'))).toBe(false)
  })
})
