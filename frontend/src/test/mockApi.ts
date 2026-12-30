import { vi } from 'vitest'
import { api } from '@/api/client'
import type { Problem } from '@/api/problem'
import type { FakeAnswer } from '@/demo/api/fakeGroups'
import {
  inMemoryApi,
  type Method,
  type RequestInit,
} from '@/demo/api/inMemoryApi'
import { fakeDevices } from './push'

export {
  defaultCategories,
  euros,
  testAccount,
  testCategory,
  testId,
  testTransaction,
  testUser,
} from '@/demo/api/inMemoryApi'

/** The answer as openapi-fetch gives it to the app. */
function fetched({ status, data, code }: FakeAnswer) {
  const response = new Response(null, { status })
  if (status < 300) {
    return { data, response }
  }
  const error: Problem = { title: 'Error', status, code: code ?? 'error' }
  return { error, response }
}

/**
 * Puts the in-memory API (`inMemoryApi`) behind the app's API client, with the data a test gives it,
 * and the devices that get notifications, which only the tests have.
 *
 * Returns the spies, to check what was sent or to make one call fail with `mockImplementationOnce`,
 * and the in-memory API's state.
 */
export function mockApi(seed?: Parameters<typeof inMemoryApi>[0]) {
  const { request, ...state } = inMemoryApi(seed)
  const notifications = fakeDevices()
  const answering = (method: Method) =>
    (async (path: string, init?: RequestInit) => {
      // A file goes as its bytes, as the network would send it.
      const file = init?.body instanceof Blob ? init.body : undefined
      const sent =
        file === undefined
          ? init
          : { ...init, body: new Uint8Array(await file.arrayBuffer()) }
      return fetched(
        notifications.answer(method, path, sent) ?? request(method, path, sent),
      )
    }) as never

  return {
    get: vi.spyOn(api, 'GET').mockImplementation(answering('GET')),
    post: vi.spyOn(api, 'POST').mockImplementation(answering('POST')),
    put: vi.spyOn(api, 'PUT').mockImplementation(answering('PUT')),
    patch: vi.spyOn(api, 'PATCH').mockImplementation(answering('PATCH')),
    remove: vi.spyOn(api, 'DELETE').mockImplementation(answering('DELETE')),
    ...state,
    notifications: notifications.api,
  }
}
