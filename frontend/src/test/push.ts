import { act } from '@testing-library/react'
import { vi } from 'vitest'
import type { FakeAnswer } from '@/demo/api/fakeGroups'
import type { Method, RequestInit } from '@/demo/api/inMemoryApi'

/** Invented key pairs' public halves: the shape of a real one, and nobody has their private half. */
export const PUSH_KEY = base64Url(new Uint8Array(65).fill(4))
export const NEW_PUSH_KEY = base64Url(new Uint8Array(65).fill(5))

function base64Url(bytes: Uint8Array) {
  return btoa(String.fromCharCode(...bytes))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replaceAll('=', '')
}

function bytesOf(key: string) {
  const base64 = key.replaceAll('-', '+').replaceAll('_', '/')
  return Uint8Array.from(atob(base64), (char) => char.charCodeAt(0)).buffer
}

type Device = {
  endpoint: string
  keys: { p256dh: string; auth: string }
  language: string
}

/**
 * The API's devices (#143), for the tests: the demo offers no notifications, so its API has none.
 * As the real one, a device registered again by its address keeps its id.
 */
export function fakeDevices() {
  const devices = new Map<string, Device>()
  let last = 0
  const api = {
    /** What each device is registered with, by its id. */
    devices,
    publicKey: PUSH_KEY,
  }
  function answer(
    method: Method,
    path: string,
    init: RequestInit = {},
  ): FakeAnswer | undefined {
    if (path === '/v1/notifications/key') {
      return { status: 200, data: { publicKey: api.publicKey } }
    }
    if (method === 'POST' && path === '/v1/notifications/devices') {
      const device = init.body as Device
      const id =
        [...devices].find(
          ([, { endpoint }]) => endpoint === device.endpoint,
        )?.[0] ?? `device-${++last}`
      devices.set(id, device)
      return { status: 200, data: { id } }
    }
    if (method === 'DELETE' && path === '/v1/notifications/devices/{id}') {
      return devices.delete(init.params?.path?.id ?? '')
        ? { status: 204 }
        : { status: 404, code: 'notification_device_not_found' }
    }
    return undefined
  }
  return { api, answer }
}

/**
 * A browser with push notifications, which jsdom does not have: its permission, what the person
 * answers when it asks, and the subscription it already has, made with the key `subscribedWith`.
 * Undone by `vi.unstubAllGlobals()`.
 */
export function browserWithPush({
  permission = 'default',
  answer = 'granted',
  subscribedWith,
}: {
  permission?: NotificationPermission
  answer?: NotificationPermission
  subscribedWith?: string
} = {}) {
  let made = 0
  const subscription = (key: string) => {
    made += 1
    const endpoint = `https://push.example.com/${made}`
    const current = {
      endpoint,
      options: { applicationServerKey: bytesOf(key), userVisibleOnly: true },
      toJSON: () => ({ endpoint, keys: { p256dh: 'p256dh', auth: 'auth' } }),
      unsubscribe: vi.fn(() => {
        if (browser.subscription === current) {
          browser.subscription = null
        }
        return Promise.resolve(true)
      }),
    }
    return current
  }
  const subscribe = vi.fn(
    ({ applicationServerKey }: { applicationServerKey: string }) => {
      browser.subscription = subscription(applicationServerKey)
      return Promise.resolve(browser.subscription)
    },
  )
  const notification = {
    permission,
    requestPermission: vi.fn(() => {
      notification.permission = answer
      return Promise.resolve(answer)
    }),
  }
  const browser = {
    subscription: null as ReturnType<typeof subscription> | null,
    subscribe,
    notification,
  }
  if (subscribedWith !== undefined) {
    browser.subscription = subscription(subscribedWith)
  }
  const registration = {
    pushManager: {
      subscribe,
      getSubscription: () => Promise.resolve(browser.subscription),
    },
  }
  vi.stubGlobal('Notification', notification)
  vi.stubGlobal('PushManager', class {})
  vi.stubGlobal(
    'navigator',
    // The rest stays jsdom's own.
    new Proxy(navigator, {
      has: (target, name) => name === 'serviceWorker' || name in target,
      get: (target, name) =>
        name === 'serviceWorker'
          ? {
              ready: Promise.resolve(registration),
              getRegistration: () => Promise.resolve(registration),
            }
          : (Reflect.get(target, name) as unknown),
    }),
  )
  return browser
}

/** The app comes back to the screen, as when the person returns from the device's settings. */
export async function returnToApp() {
  await act(async () => {
    document.dispatchEvent(new Event('visibilitychange', { bubbles: true }))
    await Promise.resolve()
  })
}
