import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { mockApi } from '@/test/mockApi'
import {
  browserWithPush,
  NEW_PUSH_KEY,
  PUSH_KEY,
  returnToApp,
} from '@/test/push'
import { renderApp } from '@/test/renderApp'

const networkError = new TypeError('Failed to fetch')

const IPHONE =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.6 Mobile/15E148 Safari/604.1'

function installed() {
  vi.stubGlobal('matchMedia', (media: string) => ({
    // Wide too, so that the layout is the same as in the other tests.
    matches: media === '(display-mode: standalone)' || media.includes('min'),
    media,
    addEventListener: () => {},
    removeEventListener: () => {},
  }))
}

async function openBudgets(seed?: Parameters<typeof mockApi>[0]) {
  const api = mockApi(seed)
  renderApp('/budgets')
  const card = await screen.findByRole('region', {
    name: 'Notifications on this device',
  })
  const toggle = within(card).getByRole('switch', {
    name: 'Notifications on this device',
  })
  return { ...api, card, toggle }
}

describe('notifications on this device', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  describe('turning them on', () => {
    it('asks the browser, subscribes with the key of the API and registers the device', async () => {
      const browser = browserWithPush()
      const { card, toggle, notifications } = await openBudgets()
      expect(await within(card).findByText('Off on this device.')).toBeVisible()
      expect(toggle).not.toBeChecked()

      fireEvent.click(toggle)
      // In the tap itself, or Safari would refuse to ask.
      expect(browser.notification.requestPermission).toHaveBeenCalledOnce()

      await waitFor(() => expect(toggle).toBeChecked())
      expect(card).toHaveTextContent(
        'On for this device, even with the app closed.',
      )
      expect(browser.subscribe).toHaveBeenCalledExactlyOnceWith({
        userVisibleOnly: true,
        applicationServerKey: PUSH_KEY,
      })
      expect([...notifications.devices.values()]).toEqual([
        {
          endpoint: browser.subscription!.endpoint,
          keys: { p256dh: 'p256dh', auth: 'auth' },
          language: 'en',
        },
      ])
    })

    it('shows what an alert looks like, without an amount', async () => {
      vi.useFakeTimers({ now: new Date(2026, 11, 15), toFake: ['Date'] })
      browserWithPush()
      const { card } = await openBudgets()

      expect(
        await within(card).findByText(
          'Reached 80% of its budget for December.',
        ),
      ).toBeVisible()
    })

    it('stays off when the person closes the question without an answer', async () => {
      const browser = browserWithPush({ answer: 'default' })
      const { card, toggle } = await openBudgets()
      await within(card).findByText('Off on this device.')

      fireEvent.click(toggle)

      await waitFor(() => expect(toggle).toBeEnabled())
      expect(toggle).not.toBeChecked()
      expect(browser.subscribe).not.toHaveBeenCalled()
    })

    it('says how to allow them again when the person refuses', async () => {
      browserWithPush({ answer: 'denied' })
      const { card, toggle } = await openBudgets()
      await within(card).findByText('Off on this device.')

      fireEvent.click(toggle)

      expect(
        await within(card).findByText(/are blocked on this device/),
      ).toBeVisible()
      expect(toggle).toBeDisabled()
    })

    it('says when the API cannot be reached, and leaves nothing on', async () => {
      const browser = browserWithPush()
      const { card, toggle, post } = await openBudgets()
      await within(card).findByText('Off on this device.')
      post.mockRejectedValueOnce(networkError)

      fireEvent.click(toggle)

      expect(await within(card).findByRole('alert')).toHaveTextContent(
        'Could not reach MoneyTrail.',
      )
      expect(toggle).not.toBeChecked()
      expect(browser.subscription).toBeNull()

      fireEvent.click(toggle)
      await waitFor(() => expect(toggle).toBeChecked())
      expect(within(card).queryByRole('alert')).not.toBeInTheDocument()
    })

    it('says when the browser could not do it', async () => {
      const browser = browserWithPush()
      browser.subscribe.mockRejectedValueOnce(
        new DOMException('Registration failed', 'AbortError'),
      )
      const { card, toggle } = await openBudgets()
      await within(card).findByText('Off on this device.')

      fireEvent.click(toggle)

      expect(await within(card).findByRole('alert')).toHaveTextContent(
        'This browser could not turn notifications on.',
      )
      expect(toggle).not.toBeChecked()
    })
  })

  describe('turning them off', () => {
    it('removes the device from the API and the subscription from the browser', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { toggle, notifications } = await openBudgets()
      await waitFor(() => expect(toggle).toBeChecked())
      expect(notifications.devices.size).toBe(1)

      fireEvent.click(toggle)

      await waitFor(() => expect(toggle).not.toBeChecked())
      expect(notifications.devices.size).toBe(0)
      expect(browser.subscription).toBeNull()
    })

    it('leaves them on when the API cannot be reached, and says so', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { card, toggle, remove } = await openBudgets()
      await waitFor(() => expect(toggle).toBeChecked())
      remove.mockRejectedValueOnce(networkError)

      fireEvent.click(toggle)

      expect(await within(card).findByRole('alert')).toHaveTextContent(
        'Could not reach MoneyTrail.',
      )
      expect(toggle).toBeChecked()
      expect(browser.subscription).not.toBeNull()
    })

    it('stays off when the check of a moment before answers later', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { toggle, post } = await openBudgets()
      await waitFor(() => expect(toggle).toBeChecked())
      let answerCheck = () => {}
      const answer = post.getMockImplementation() as unknown as (
        path: string,
        init: unknown,
      ) => Promise<unknown>
      post.mockImplementationOnce(
        ((path: string, init: unknown) =>
          new Promise((resolve) => {
            answerCheck = () => resolve(answer(path, init))
          })) as never,
      )
      await returnToApp()
      await waitFor(() => expect(post).toHaveBeenCalledTimes(2))

      fireEvent.click(toggle)
      await waitFor(() => expect(toggle).not.toBeChecked())
      await act(async () => {
        answerCheck()
        await new Promise((resolve) => setTimeout(resolve, 50))
      })

      expect(toggle).not.toBeChecked()
      expect(browser.subscription).toBeNull()
    })

    it('is done too when the API had already forgotten the device', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { toggle, notifications } = await openBudgets()
      await waitFor(() => expect(toggle).toBeChecked())
      notifications.devices.clear()

      fireEvent.click(toggle)

      await waitFor(() => expect(toggle).not.toBeChecked())
      expect(browser.subscription).toBeNull()
    })
  })

  describe('where they cannot be turned on', () => {
    it('gives the steps to add the app to the Home Screen on an iPhone', async () => {
      vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE)
      const { card, toggle } = await openBudgets()

      expect(
        await within(card).findByText(/only gives notifications to apps on/),
      ).toBeVisible()
      expect(
        within(card)
          .getAllByRole('listitem')
          .map((step) => step.textContent),
      ).toEqual([
        'Tap Share. In Safari on iOS 26, it is in the ⋯ menu.',
        'Choose Add to Home Screen. You may need to scroll down to find it.',
        'Tap Add.',
      ])
      expect(card).toHaveTextContent('Then open it from the Home Screen')
      expect(toggle).toBeDisabled()
    })

    it('says that a browser without notifications has none', async () => {
      const { card, toggle } = await openBudgets()

      expect(
        await within(card).findByText(/This browser has no notifications/),
      ).toBeVisible()
      expect(toggle).toBeDisabled()
    })

    it.each([
      ['in a browser', () => {}, 'Open the site settings'],
      [
        'in the installed app',
        installed,
        'Open the settings of the MoneyTrail app on this device',
      ],
      [
        'in the app on an iPhone',
        () => {
          vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE)
          installed()
        },
        'Open the Settings app, choose Notifications, then MoneyTrail',
      ],
    ])(
      'says how to allow them again where they are blocked, %s',
      async (_, where, steps) => {
        where()
        browserWithPush({ permission: 'denied' })
        const { card, toggle } = await openBudgets()

        expect(
          await within(card).findByText(/are blocked on this device/),
        ).toBeVisible()
        expect(card).toHaveTextContent(steps)
        expect(toggle).toBeDisabled()
      },
    )

    it('notices when they were allowed again meanwhile', async () => {
      const browser = browserWithPush({ permission: 'denied' })
      const { card, toggle } = await openBudgets()
      await within(card).findByText(/are blocked on this device/)

      browser.notification.permission = 'default'
      await returnToApp()

      expect(await within(card).findByText('Off on this device.')).toBeVisible()
      expect(toggle).toBeEnabled()
    })
  })

  describe('when the app opens', () => {
    it('registers a turned-on device again, whatever the page', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { notifications } = mockApi()
      renderApp('/accounts')

      await waitFor(() => expect(notifications.devices.size).toBe(1))
      const [device] = notifications.devices.values()
      expect(device.endpoint).toBe(browser.subscription!.endpoint)
      expect(browser.notification.requestPermission).not.toHaveBeenCalled()
    })

    it('registers nothing where they are off, or before signing in', async () => {
      browserWithPush({ permission: 'granted' })
      const { get, post } = mockApi()
      const { unmount } = renderApp('/accounts')
      await screen.findByRole('heading', { level: 1, name: 'Accounts' })
      expect(get).not.toHaveBeenCalledWith('/v1/notifications/key')
      expect(post).not.toHaveBeenCalled()
      unmount()

      browserWithPush({ permission: 'granted', subscribedWith: PUSH_KEY })
      const signedOut = mockApi({ user: null })
      renderApp('/')
      await screen.findByRole('heading', { name: 'Sign in to MoneyTrail' })
      expect(signedOut.post).not.toHaveBeenCalled()
    })

    it('keeps the device in the language of the app, back and forth', async () => {
      browserWithPush({ permission: 'granted', subscribedWith: PUSH_KEY })
      const { notifications } = mockApi()
      renderApp('/accounts')
      const languages = () =>
        [...notifications.devices.values()].map(({ language }) => language)
      await waitFor(() => expect(languages()).toEqual(['en']))

      await act(() => i18n.changeLanguage('pt-PT'))
      await waitFor(() => expect(languages()).toEqual(['pt-PT']))
      await act(() => i18n.changeLanguage('en'))
      await waitFor(() => expect(languages()).toEqual(['en']))
    })

    it('subscribes again when the app has another key pair', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const old = browser.subscription!
      const { notifications } = mockApi()
      notifications.publicKey = NEW_PUSH_KEY
      renderApp('/accounts')

      await waitFor(() => expect(notifications.devices.size).toBe(1))
      expect(old.unsubscribe).toHaveBeenCalledOnce()
      const [device] = notifications.devices.values()
      expect(device.endpoint).toBe(browser.subscription!.endpoint)
      expect(device.endpoint).not.toBe(old.endpoint)
    })
  })

  describe('signing out', () => {
    async function signOut() {
      fireEvent.click(
        await screen.findByRole('button', { name: 'Your account' }),
      )
      fireEvent.click(await screen.findByRole('button', { name: 'Sign out' }))
    }

    it('turns them off on this device before the session ends', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { notifications } = mockApi()
      const registeredAtLogout: number[] = []
      vi.spyOn(globalThis, 'fetch').mockImplementation(() => {
        registeredAtLogout.push(notifications.devices.size)
        return Promise.resolve(new Response(null, { status: 204 }))
      })
      renderApp('/accounts')
      await waitFor(() => expect(notifications.devices.size).toBe(1))

      await signOut()

      await screen.findByRole('heading', { name: 'Sign in to MoneyTrail' })
      expect(registeredAtLogout).toEqual([0])
      expect(browser.subscription).toBeNull()
    })

    it('goes on when the API cannot remove the device, which gets nothing anyway', async () => {
      const browser = browserWithPush({
        permission: 'granted',
        subscribedWith: PUSH_KEY,
      })
      const { notifications, remove } = mockApi()
      remove.mockRejectedValueOnce(networkError)
      vi.spyOn(globalThis, 'fetch').mockResolvedValue(
        new Response(null, { status: 204 }),
      )
      renderApp('/accounts')
      await waitFor(() => expect(notifications.devices.size).toBe(1))

      await signOut()

      await screen.findByRole('heading', { name: 'Sign in to MoneyTrail' })
      expect(browser.subscription).toBeNull()
    })
  })
})
