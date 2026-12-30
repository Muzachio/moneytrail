import {
  keepPreviousData,
  type QueryClient,
  useMutation,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { isLanguage, type Language } from '@/i18n/language'
import {
  currentSubscription,
  pushObstacle,
  type PushObstacle,
  subscribe,
  subscribedWith,
} from '@/pwa/push'
import { api } from './client'
import { dataOrThrow } from './problem'

/** Whether this device gets notifications, with its id at the API when it does, or why it cannot. */
export type DeviceNotifications =
  { state: 'on'; id: string } | { state: 'off' | PushObstacle }

const deviceKey = ['notification-device'] as const

async function publicKey() {
  return dataOrThrow(await api.GET('/v1/notifications/key')).publicKey
}

/** Tells the API where this device takes notifications, and in which language it wants them. */
async function register(
  subscription: PushSubscription,
  language: Language,
): Promise<DeviceNotifications> {
  const { endpoint = '', keys = {} } = subscription.toJSON()
  const { id } = dataOrThrow(
    await api.POST('/v1/notifications/devices', {
      body: {
        endpoint,
        keys: { p256dh: keys.p256dh, auth: keys.auth },
        language,
      },
    }),
  )
  return { state: 'on', id }
}

async function subscribeAndRegister(key: string, language: Language) {
  const subscription = await subscribe(key)
  try {
    return await register(subscription, language)
  } catch (error) {
    // Off is off: a subscription left behind would turn itself on the next time the app opens.
    await subscription.unsubscribe()
    throw error
  }
}

/** What the browser says, registering the device again when its notifications are on. */
async function checkDevice(language: Language): Promise<DeviceNotifications> {
  const obstacle = pushObstacle()
  if (obstacle !== undefined) {
    return { state: obstacle }
  }
  const subscription = await currentSubscription()
  if (subscription === null) {
    return { state: 'off' }
  }
  const key = await publicKey()
  if (subscribedWith(subscription, key)) {
    return register(subscription, language)
  }
  // The app has another key pair now (docs/deploy.md), which the old subscription refuses.
  await subscription.unsubscribe()
  return subscribeAndRegister(key, language)
}

function useAppLanguage(): Language {
  const { i18n } = useTranslation()
  return isLanguage(i18n.resolvedLanguage) ? i18n.resolvedLanguage : 'en'
}

/**
 * This device's notifications (ADR-0022). Where they are on, asking registers the device again, so
 * that it stays the signed-in person's and in the language the app has: once when the app opens
 * (AppLayout), whenever it comes back to the screen, and when the language changes.
 */
export function useDeviceNotifications({ enabled = true } = {}) {
  const language = useAppLanguage()
  return useQuery({
    queryKey: [...deviceKey, language],
    queryFn: () => checkDevice(language),
    enabled,
    staleTime: Infinity,
    // Also what brings news of a permission changed in the device's settings meanwhile.
    refetchOnWindowFocus: 'always',
    // Another language replaces this one at the API: going back to it must register it again.
    gcTime: 0,
    placeholderData: keepPreviousData,
  })
}

function useDeviceChange<TInput>(
  mutationFn: (input: TInput) => Promise<DeviceNotifications>,
) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn,
    // A check still on its way would answer how the device was before this change.
    onMutate: () => queryClient.cancelQueries({ queryKey: deviceKey }),
    onSuccess: (device) =>
      queryClient.setQueriesData({ queryKey: deviceKey }, device),
  })
}

/**
 * Turns notifications on, once the person has answered the browser's question. It takes the answer
 * instead of asking: Safari only lets a page ask while it handles the tap itself.
 */
export function useTurnOnNotifications() {
  const language = useAppLanguage()
  return useDeviceChange(async (answer: Promise<NotificationPermission>) => {
    const permission = await answer
    return permission === 'granted'
      ? subscribeAndRegister(await publicKey(), language)
      : { state: permission === 'denied' ? 'blocked' : 'off' }
  })
}

async function removeDevice(id: string) {
  const { error, response } = await api.DELETE(
    '/v1/notifications/devices/{id}',
    { params: { path: { id } } },
  )
  // Gone already: what was asked for.
  if (!response.ok && response.status !== 404) {
    dataOrThrow({ error, response })
  }
}

async function unsubscribe() {
  await (await currentSubscription())?.unsubscribe()
}

/** Turns notifications off for the device with this id at the API, this one. */
export function useTurnOffNotifications() {
  return useDeviceChange(async (id: string) => {
    // The API first: when it cannot be reached, notifications are still on and the switch says so.
    await removeDevice(id)
    await unsubscribe()
    return { state: 'off' }
  })
}

/**
 * Turns notifications off on this device as its person signs out, while there is still a session to
 * do it with. Nothing here stops them from signing out: without the subscription nothing reaches the
 * device, and the API deletes one it could not remove the next time it sends something to it.
 */
export async function forgetDevice(queryClient: QueryClient) {
  const device = queryClient
    .getQueriesData<DeviceNotifications>({ queryKey: deviceKey })
    .map(([, data]) => data)
    .find((data) => data?.state === 'on')
  await Promise.allSettled([
    device?.state === 'on' && removeDevice(device.id),
    unsubscribe(),
  ])
  if (device?.state === 'on') {
    // For the switch, if signing out then fails and the person stays.
    queryClient.setQueriesData<DeviceNotifications>(
      { queryKey: deviceKey },
      { state: 'off' },
    )
  }
}
