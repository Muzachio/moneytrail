import { describe, expect, it, vi } from 'vitest'
import source from '../public/push-sw.js?raw'

const message = {
  title: 'Food: 80% spent',
  body: 'The December budget is almost used up.',
  tag: 'budget/1/2026-12/80',
  path: '/budgets',
  language: 'en',
}

/** Runs the file as a browser does, in a service worker whose app has these windows open. */
function serviceWorker(windows: { focus: () => Promise<void> }[] = []) {
  const listeners = new Map<string, (event: object) => void>()
  const showNotification = vi.fn(() => Promise.resolve())
  const openWindow = vi.fn(() => Promise.resolve(null))
  const matchAll = vi.fn(() => Promise.resolve(windows))
  new Function('self', source)({
    addEventListener: (type: string, listener: (event: object) => void) =>
      listeners.set(type, listener),
    registration: { showNotification },
    clients: { matchAll, openWindow },
  })

  /** Resolves with what the service worker asked the browser to keep it running for. */
  const dispatch = async (type: string, event: object) => {
    const waitUntil = vi.fn<(work: Promise<unknown>) => void>()
    listeners.get(type)?.({ ...event, waitUntil })
    expect(waitUntil).toHaveBeenCalledOnce()
    await waitUntil.mock.calls[0][0]
  }
  return { dispatch, showNotification, openWindow, matchAll }
}

describe('the service worker, on a push message', () => {
  it('shows it as the server wrote it', async () => {
    const worker = serviceWorker()

    await worker.dispatch('push', { data: { json: () => message } })

    expect(worker.showNotification).toHaveBeenCalledExactlyOnceWith(
      'Food: 80% spent',
      {
        body: 'The December budget is almost used up.',
        lang: 'en',
        icon: '/pwa-192x192.png',
        tag: 'budget/1/2026-12/80',
        data: { path: '/budgets' },
      },
    )
  })
})

describe('the service worker, on a tap on the notification', () => {
  const tapped = () => ({
    notification: { close: vi.fn(), data: { path: '/budgets' } },
  })

  it('opens the page it leads to when the app is closed', async () => {
    const worker = serviceWorker()
    const event = tapped()

    await worker.dispatch('notificationclick', event)

    expect(event.notification.close).toHaveBeenCalledOnce()
    expect(worker.openWindow).toHaveBeenCalledExactlyOnceWith('/budgets')
  })

  it('brings the app forward when it is open, without loading a page over what is there', async () => {
    const open = { focus: vi.fn(() => Promise.resolve()) }
    const worker = serviceWorker([open])

    await worker.dispatch('notificationclick', tapped())

    expect(open.focus).toHaveBeenCalledOnce()
    expect(worker.openWindow).not.toHaveBeenCalled()
    expect(worker.matchAll).toHaveBeenCalledWith({
      type: 'window',
      includeUncontrolled: true,
    })
  })
})
