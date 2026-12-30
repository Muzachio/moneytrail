import {
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { onPhone } from '@/test/phone'
import { choose } from '@/test/statements'
import { openDemo } from './openDemo'

// The API's client keeps the `fetch` it finds when it loads, so this one is there before it.
const { network } = vi.hoisted(() => {
  const network = vi.fn(() => Promise.reject(new TypeError('Failed to fetch')))
  globalThis.fetch = network
  return { network }
})

let close = () => {}

function openAt(path: string) {
  window.history.replaceState(null, '', path)
  const demo = openDemo()
  close = demo.close
  return render(demo.app)
}

const banner = () => screen.findByRole('complementary', { name: 'Demo' })

describe('openDemo', () => {
  beforeEach(() => {
    // Late enough in the month for Ana to have recorded a bit of everything.
    vi.useFakeTimers({ now: new Date(2026, 9, 25, 12), toFake: ['Date'] })
  })

  afterEach(() => {
    close()
    window.history.replaceState(null, '', '/')
    vi.useRealTimers()
    vi.unstubAllGlobals()
    // Nothing the demo does may reach the API.
    expect(network).not.toHaveBeenCalled()
  })

  it('opens the app without signing in, and says on the page that it is a demo', async () => {
    openAt('/demo')

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Summary' }),
    ).toBeInTheDocument()
    expect(await screen.findByText('Mercearia Ribeiro')).toBeInTheDocument()
    expect(await banner()).toHaveTextContent('invented data')
    // The API's status says nothing here.
    expect(screen.queryByText(/API/)).not.toBeInTheDocument()
  })

  it('says so on a phone too, and on a page that does not exist', async () => {
    onPhone()
    openAt('/demo/nowhere')

    expect(await banner()).toBeInTheDocument()
  })

  it('is left for the real app from the banner and the account menu, with nobody to sign out', async () => {
    openAt('/demo/accounts')

    const leave = within(await banner()).getByRole('link', {
      name: 'Leave the demo',
    })
    // Not a link of the demo's own pages, which are all under /demo.
    expect(leave).toHaveAttribute('href', '/')
    expect(await screen.findByRole('link', { name: 'Groups' })).toHaveAttribute(
      'href',
      '/demo/groups',
    )

    fireEvent.click(await screen.findByRole('button', { name: 'Your account' }))
    const menu = await screen.findByRole('dialog')
    expect(
      within(menu).getByRole('link', { name: 'Leave the demo' }),
    ).toHaveAttribute('href', '/')
    expect(
      within(menu).queryByRole('button', { name: 'Sign out' }),
    ).not.toBeInTheDocument()
  })

  it('moves the balance of the account when an expense is recorded', async () => {
    openAt('/demo/accounts')
    const wallet = async () =>
      (await screen.findByText('Wallet')).closest('li, tr, [role="row"]')!
    expect(await wallet()).toHaveTextContent('€44.80')

    fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'New transaction',
    })
    fireEvent.click(await within(dialog).findByRole('radio', { name: 'Food' }))
    const fill = (label: string, value: string) =>
      fireEvent.change(within(dialog).getByLabelText(label), {
        target: { value },
      })
    fill('Amount', '4.80')
    fill('Description', 'Pastries')
    const paidFrom = within(dialog).getByLabelText('Paid from')
    fill(
      'Paid from',
      within(paidFrom).getByRole<HTMLOptionElement>('option', {
        name: /^Wallet/,
      }).value,
    )
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await waitFor(async () =>
      expect(await wallet()).toHaveTextContent('€40.00'),
    )
  })

  it('imports the example statement on the device', async () => {
    // Node's own, which its `Request` reads as a browser's does; jsdom's would be sent as text.
    const node = await vi.importActual<{ File: typeof File }>('node:buffer')
    vi.stubGlobal('File', node.File)
    openAt('/demo/accounts')
    fireEvent.keyDown(
      await screen.findByRole('button', { name: /Main account/ }),
      { key: 'Enter' },
    )
    fireEvent.click(
      await screen.findByRole('menuitem', { name: 'Import statement' }),
    )
    expect(await screen.findByText(/sent nowhere/)).toBeVisible()
    fireEvent.click(screen.getByRole('button', { name: 'Use an example' }))
    expect(await screen.findByText('example-statement.csv')).toBeVisible()
    const next = () => screen.getByRole('button', { name: 'Continue' })
    fireEvent.click(next())
    await screen.findByRole('heading', { name: 'What each column holds' })

    for (const [column, role] of [
      ['Date', 'date'],
      ['Description', 'description'],
      ['Debit', 'debit'],
      ['Credit', 'credit'],
    ]) {
      choose(`What the column ${column} holds`, role)
    }
    await waitFor(() => expect(next()).toBeEnabled())
    fireEvent.click(next())
    // The purchase that the demo's receipt already recorded.
    expect(
      await screen.findByRole('checkbox', { name: 'Import MERCEARIA RIBEIRO' }),
    ).not.toBeChecked()
    fireEvent.click(
      screen.getByRole('button', { name: 'Import 5 transactions' }),
    )

    expect(
      await screen.findByRole('heading', { name: /^5 transactions imported/ }),
    ).toBeVisible()
  })

  it('has budgets to change, and nothing about notifications', async () => {
    openAt('/demo/budgets')
    const list = await screen.findByRole('region', { name: 'By category' })
    expect(within(list).getAllByRole('listitem')).toHaveLength(3)
    expect(screen.queryByText(/notification/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()

    fireEvent.click(
      screen.getByRole('button', { name: 'Set a budget for Bills' }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: 'Budget for Bills',
    })
    fireEvent.change(within(dialog).getByLabelText('Monthly limit'), {
      target: { value: '100' },
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }))

    await waitFor(() =>
      expect(within(list).getAllByRole('listitem')).toHaveLength(4),
    )
  })

  it('starts over in the other language', async () => {
    openAt('/demo/transactions')
    expect((await screen.findAllByText('Groceries')).length).toBeGreaterThan(0)

    fireEvent.click(screen.getByRole('button', { name: 'Your account' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Português' }))

    expect(
      (await screen.findAllByText('Compras do supermercado')).length,
    ).toBeGreaterThan(0)
    expect(screen.queryByText('Groceries')).not.toBeInTheDocument()
  })

  it('says why nobody can be invited, and forgets a dismissed suggestion', async () => {
    openAt('/demo/groups')
    fireEvent.click(await screen.findByText('Weekend in Porto'))

    fireEvent.click(await screen.findByRole('button', { name: 'Dismiss' }))
    expect(localStorage).toHaveLength(0)

    fireEvent.click(screen.getByRole('button', { name: 'Invite people' }))
    const dialog = await screen.findByRole('dialog', { name: 'Invite people' })
    expect(dialog).toHaveTextContent('nobody to invite in the demo')
    expect(
      within(dialog).queryByRole('button', { name: 'Create invite link' }),
    ).not.toBeInTheDocument()
  })
})
