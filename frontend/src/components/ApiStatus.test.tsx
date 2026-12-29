import { onlineManager } from '@tanstack/react-query'
import { act, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import { mockApi } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

/**
 * The API of `mockApi`, which a test takes away and brings back. For every path, or only the ones
 * they are given, `down` refuses the requests, `broken` answers with a server error and `stuck`
 * takes them without answering, until the app gives up on them or the API is back `up`.
 */
function apiThatGoesAway(options?: Parameters<typeof mockApi>[0]) {
  const { get } = mockApi(options)
  const answer = get.getMockImplementation() as unknown as FakeGet
  const refuse: FakeGet = () => Promise.reject(new TypeError('Failed to fetch'))
  const serverError: FakeGet = () =>
    Promise.resolve({ response: new Response(null, { status: 500 }) })
  let waiting: (() => void)[] = []
  const keepWaiting: FakeGet = (path, init) =>
    new Promise((resolve, reject) => {
      waiting.push(() => resolve(answer(path, init)))
      init?.signal?.addEventListener('abort', () =>
        reject(init.signal?.reason as Error),
      )
    })
  let respond = answer
  vi.spyOn(api, 'GET').mockImplementation(((path, init) =>
    respond(path, init)) as FakeGet as unknown as typeof api.GET)
  const only =
    (trouble: FakeGet) =>
    (...paths: string[]) => {
      respond = (path, init) =>
        paths.length === 0 || paths.includes(path)
          ? trouble(path, init)
          : answer(path, init)
    }
  return {
    down: only(refuse),
    broken: only(serverError),
    stuck: only(keepWaiting),
    up: () => {
      respond = answer
      waiting.forEach((answerNow) => answerNow())
      waiting = []
    },
  }
}

const pass = (seconds: number) =>
  act(() => vi.advanceTimersByTimeAsync(seconds * 1000))

type FakeGet = (
  path: string,
  init?: { signal?: AbortSignal },
) => Promise<unknown>

describe('ApiStatus', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers()
    // The browser's own clock runs this one, which the fake timers do not move.
    vi.spyOn(AbortSignal, 'timeout').mockImplementation((milliseconds) => {
      const controller = new AbortController()
      setTimeout(() => controller.abort(), milliseconds)
      return controller.signal
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    onlineManager.setOnline(true)
  })

  it('shows the API as online when the health check answers UP', async () => {
    const { get } = mockApi()

    renderApp()
    await pass(1)

    expect(screen.getByText('API online')).toBeInTheDocument()
    expect(get).toHaveBeenCalledWith('/v1/health', expect.anything())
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

  it('stops saying online when the API takes the checks and never answers', async () => {
    const server = apiThatGoesAway()
    renderApp()
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()

    server.stuck()
    await pass(35)
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    await pass(75)
    expect(screen.getByText('API offline')).toBeInTheDocument()

    server.up()
    await pass(35)
    expect(screen.getByText('API online')).toBeInTheDocument()
  })

  it('does not say online while a page goes on waiting for its data', async () => {
    const server = apiThatGoesAway()
    server.stuck('/v1/accounts')
    renderApp('/accounts')
    await pass(3)
    expect(screen.getByText('API online')).toBeInTheDocument()

    await pass(3)
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    // Two more good health checks change nothing: the page is still waiting.
    await pass(60)
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    server.up()
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()
  })

  it('does not say online while a page could not load its data', async () => {
    const server = apiThatGoesAway()
    server.broken('/v1/accounts')
    renderApp('/accounts')
    await pass(1)
    expect(screen.getByText(/Could not load your accounts/)).toBeInTheDocument()
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    // The next good health check loads the page again, which has not worked yet.
    server.stuck('/v1/accounts')
    await pass(30)
    expect(screen.queryByText(/Could not load your accounts/)).toBeNull()
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    server.up()
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()
  })

  it('goes on saying online when the API refuses what a page asks for', async () => {
    mockApi()

    renderApp('/groups/00000000-0000-7000-8000-000000000000', { retries: true })
    // The app asks three more times, 7 seconds in all, but it had its answer from the first.
    await pass(6)
    expect(screen.getByText('Loading the group…')).toBeInTheDocument()
    expect(screen.getByText('API online')).toBeInTheDocument()

    await pass(2)
    expect(
      screen.getByRole('heading', { name: 'This group is not available' }),
    ).toBeInTheDocument()
    expect(screen.getByText('API online')).toBeInTheDocument()
  })

  it('does not say online while the phone has no network', async () => {
    mockApi()
    renderApp()
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()

    onlineManager.setOnline(false)
    await pass(35)
    expect(screen.getByText('Checking API…')).toBeInTheDocument()

    onlineManager.setOnline(true)
    await pass(1)
    expect(screen.getByText('API online')).toBeInTheDocument()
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
