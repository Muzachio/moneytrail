import { useSyncExternalStore } from 'react'

// The offer on a group's page to record the person's share in their accounts (GroupMirrorOffer),
// once they said no to it. Kept on the device, like the install offer's answer: it is only about
// what this screen suggests, and the group's menu keeps the option everywhere.

const storageKey = (groupId: string) =>
  `moneytrail.groupMirrorOffer.${groupId}.dismissed`

/** Dismissed during this visit: remembered even where storage is blocked. */
const dismissedNow = new Set<string>()
const listeners = new Set<() => void>()

function isDismissed(groupId: string) {
  if (dismissedNow.has(groupId)) {
    return true
  }
  try {
    return localStorage.getItem(storageKey(groupId)) !== null
  } catch {
    // Storage can be blocked by privacy settings; then only this visit remembers.
    return false
  }
}

/**
 * Keeps the offer away for this group, for good on this device unless it is not to `remember` it, as
 * in the demo, which starts again from the same data on every visit.
 */
export function dismissMirrorOffer(groupId: string, { remember = true } = {}) {
  dismissedNow.add(groupId)
  if (remember) {
    try {
      localStorage.setItem(storageKey(groupId), '1')
    } catch {
      // Storage blocked: the offer stays away for this visit only.
    }
  }
  for (const listener of listeners) {
    listener()
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useMirrorOfferDismissed(groupId: string) {
  return useSyncExternalStore(subscribe, () => isDismissed(groupId))
}
