import { isIos, isStandalone } from './install'

/**
 * What keeps notifications from this device (ADR-0022): an iPhone or iPad gives them only to an app
 * on its Home Screen, the browser has none, or they were refused for MoneyTrail.
 */
export type PushObstacle = 'install' | 'unsupported' | 'blocked'

export function pushObstacle(): PushObstacle | undefined {
  const supported =
    'serviceWorker' in navigator &&
    'PushManager' in window &&
    'Notification' in window
  if (!supported) {
    return isIos() && !isStandalone() ? 'install' : 'unsupported'
  }
  return Notification.permission === 'denied' ? 'blocked' : undefined
}

/** This device's subscription at its browser's push service, if notifications are on here. */
export async function currentSubscription(): Promise<PushSubscription | null> {
  if (pushObstacle() !== undefined) {
    return null
  }
  const registration = await navigator.serviceWorker.getRegistration()
  return (await registration?.pushManager.getSubscription()) ?? null
}

/** Long enough for a first visit to install the service worker. */
const SERVICE_WORKER_TIMEOUT_MS = 10_000

/** `ready` alone would wait forever where the service worker could not be registered. */
function readyServiceWorker() {
  return new Promise<ServiceWorkerRegistration>((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new DOMException('No service worker', 'TimeoutError')),
      SERVICE_WORKER_TIMEOUT_MS,
    )
    void navigator.serviceWorker.ready.then((registration) => {
      clearTimeout(timer)
      resolve(registration)
    })
  })
}

/**
 * Subscribes this device to messages signed with the key pair of `publicKey`. Rejects with a
 * `DOMException` when the browser cannot. The person must have allowed notifications before.
 */
export async function subscribe(publicKey: string): Promise<PushSubscription> {
  const { pushManager } = await readyServiceWorker()
  return pushManager.subscribe({
    // Chrome and Safari ask for this promise: every message shows a notification.
    userVisibleOnly: true,
    applicationServerKey: publicKey,
  })
}

/** Whether `subscription` takes messages signed with the key pair of `publicKey`. */
export function subscribedWith(
  subscription: PushSubscription,
  publicKey: string,
) {
  const key = subscription.options.applicationServerKey
  return key !== null && base64Url(key) === publicKey
}

function base64Url(bytes: ArrayBuffer) {
  return btoa(String.fromCharCode(...new Uint8Array(bytes)))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replaceAll('=', '')
}
