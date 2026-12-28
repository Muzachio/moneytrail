import { act, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import { mockApi } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

/**
 * The API of `mockApi`, which a test takes away and brings back: `down` answers no path, or only
 * the ones it is given.
 */
function apiThatGoesAway(options?: Parameters<typeof mockApi>[0]) {
  const { get } = mockApi(options)
  const answer = get.getMockImplementation() as unknown as FakeGet
  let gone: (path: string) => boolean = () => false
  vi.spyOn(api, 'GET').mockImplementation(((path: string, init: unknown) =>
    gone(path)
      ? Promise.reject(new TypeError('Failed to fetch'))
      : answer(path, init)) as unknown as typeof api.GET)
  return {
    down: (...paths: string[]) => {
      gone = (path) => paths.length === 0 || paths.includes(path)
    },
    up: () => {
      gone = () => false
    },
  }
}

const pass = (seconds: number) =>
  act(() => vi.advanceTimersByTimeAsync(seconds * 1000))

type FakeGet = (path: string, init: unknown) => Promise<unknown>

describe('ApiStatus', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('shows the API as online when the health check answers UP', async () => {
    const { get } = mockApi()

    renderApp()
    await pass(1)

    expect(screen.getByText('API online')).toBeInTheDocument()
    expect(get).toHaveBeenCalledWith('/v1/health')
  })

  it('waits out a deploy: checking, then the app, without an error', async () => {
    const server = apiThatGoesAway()
    server.down()

    renderApp()
    await pass(28)

    expect(screen.getByText('Checking API…')).toBeInTheDocument()
    expect(screen.queryByText('API offline')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    server.up()
    await pass(5)

    expect(screen.getByText('API online')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Your account' }),
    ).toBeInTheDocument()
  })

  it('says offline when the API stays away, and recovers without a reload', async () => {
    const server = apiThatGoesAway()
    server.down()

    renderApp()
    await pass(33)

    expect(screen.getByText('API offline')).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent(
      /Could not load your account/,
    )

    // The checks go on, and the badge does not go back to "checking" with each of them.
    await pass(35)
    expect(screen.getByText('API offline')).toBeInTheDocument()

    server.up()
    await pass(35)

    expect(screen.getByText('API online')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Your account' }),
    ).toBeInTheDocument()
  })

  it('stops saying online when the API goes away after it had answered', async () => {
    const server = apiThatGoesAway()
    renderApp()
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()

    server.down()
    await pass(30)
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    await pass(33)
    expect(screen.getByText('API offline')).toBeInTheDocument()
  })

  it('loads again what a page could not load, once the API answers', async () => {
    const server = apiThatGoesAway()
    server.down('/v1/accounts')
    renderApp('/accounts')
    await pass(1)
    expect(screen.getByText(/Could not load your accounts/)).toBeInTheDocument()

    server.up()
    await pass(30)

    expect(
      screen.queryByText(/Could not load your accounts/),
    ).not.toBeInTheDocument()
  })
})
