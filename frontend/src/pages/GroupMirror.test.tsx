import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { testGroup, testMember, type TestGroup } from '@/demo/api/fakeGroups'
import { euros, mockApi, testAccount, testUser } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

const me = testMember({ userId: testUser.id, name: testUser.name })

function portoWeekend(overrides: Partial<TestGroup> = {}) {
  return testGroup({
    name: 'Porto weekend',
    members: [testMember({ name: 'Rita' }), me],
    ...overrides,
  })
}

/** Radix opens its menus on pointerdown, which jsdom does not send with a click; Enter works. */
async function openMirrorDialog() {
  fireEvent.keyDown(
    await screen.findByRole('button', {
      name: 'More actions for Porto weekend',
    }),
    { key: 'Enter' },
  )
  fireEvent.click(
    await screen.findByRole('menuitem', { name: 'Record in my accounts' }),
  )
  return screen.findByRole('dialog', { name: 'Record in my accounts' })
}

/** The mirror of a group in the person's own ledger (#94), from the group's page. */
describe('GroupPage, recording my share in my accounts', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('turns it on with the chosen account, and the group account then shows on the accounts page', async () => {
    const group = portoWeekend({ myBalance: euros(-2100) })
    const checking = testAccount({ name: 'Everyday checking' })
    const savings = testAccount({ name: 'Savings', type: 'SAVINGS' })
    const { put, mirrors } = mockApi({
      groups: [group],
      accounts: [checking, savings],
    })
    renderApp(`/groups/${group.id}`)

    const dialog = await openMirrorDialog()
    expect(
      await within(dialog).findByText(/Earlier expenses come in only/),
    ).toBeInTheDocument()
    fireEvent.change(within(dialog).getByLabelText('Paid from'), {
      target: { value: savings.id },
    })
    expect(
      within(dialog).getByRole('option', { name: 'Other' }),
    ).toHaveProperty('selected', true)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Turn on' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(put).toHaveBeenCalledWith(
      '/v1/groups/{id}/mirror',
      expect.objectContaining({
        params: expect.objectContaining({
          header: { 'Idempotency-Key': expect.any(String) },
        }) as unknown,
        body: expect.objectContaining({ accountId: savings.id }) as unknown,
      }),
    )
    expect(mirrors.get(group.id)).toMatchObject({ enabled: true })

    renderApp('/accounts')
    const groups = await screen.findByRole('region', { name: 'Groups' })
    expect(within(groups).getByText('Porto weekend')).toBeInTheDocument()
    expect(within(groups).getByText('Group · you owe')).toBeInTheDocument()
  })

  it('turns it off again', async () => {
    const group = portoWeekend()
    const checking = testAccount({ name: 'Everyday checking' })
    const { remove, mirrors } = mockApi({
      groups: [group],
      accounts: [checking],
    })
    renderApp(`/groups/${group.id}`)

    let dialog = await openMirrorDialog()
    fireEvent.click(
      await within(dialog).findByRole('button', { name: 'Turn on' }),
    )
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )

    dialog = await openMirrorDialog()
    expect(await within(dialog).findByText(/It is on/)).toBeInTheDocument()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Turn off' }))

    await waitFor(() =>
      expect(mirrors.get(group.id)).toMatchObject({ enabled: false }),
    )
    expect(remove).toHaveBeenCalledWith(
      '/v1/groups/{id}/mirror',
      expect.anything(),
    )
  })

  it('asks for an account of their own first', async () => {
    const group = portoWeekend()
    mockApi({ groups: [group], accounts: [] })
    renderApp(`/groups/${group.id}`)

    const dialog = await openMirrorDialog()

    expect(
      await within(dialog).findByText(
        'You need an account of your own for this.',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByRole('button', { name: 'Turn on' }),
    ).not.toBeInTheDocument()
  })
})

const offerTitle = 'Count your share in your spending?'

/** The offer on the group's page to record the share early (#183). */
describe('GroupPage, the offer to record my share', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('is there after creating a group', async () => {
    mockApi()
    renderApp('/groups')

    fireEvent.click(await screen.findByRole('button', { name: 'New group' }))
    const dialog = await screen.findByRole('dialog', { name: 'New group' })
    fireEvent.change(within(dialog).getByLabelText('Name'), {
      target: { value: 'Porto weekend' },
    })
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Create group' }),
    )

    expect(
      await screen.findByRole('region', { name: offerTitle }),
    ).toBeInTheDocument()
  })

  it('opens the dialog, turns nothing on by itself, and goes away once it is on', async () => {
    const group = portoWeekend()
    const { put, mirrors } = mockApi({
      groups: [group],
      accounts: [testAccount({ name: 'Everyday checking' })],
    })
    renderApp(`/groups/${group.id}`)

    const offer = await screen.findByRole('region', { name: offerTitle })
    const accept = within(offer).getByRole('button', {
      name: 'Record in my accounts',
    })
    fireEvent.click(accept)
    let dialog = await screen.findByRole('dialog', {
      name: 'Record in my accounts',
    })
    expect(put).not.toHaveBeenCalled()

    // Closed without turning it on: the offer stays, with the focus where it was.
    fireEvent.keyDown(dialog, { key: 'Escape' })
    await waitFor(() => expect(accept).toHaveFocus())

    fireEvent.click(accept)
    dialog = await screen.findByRole('dialog', {
      name: 'Record in my accounts',
    })
    fireEvent.click(
      await within(dialog).findByRole('button', { name: 'Turn on' }),
    )
    // The offer is gone by now, so the menu, where the option stays, gets the focus.
    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: 'More actions for Porto weekend' }),
      ).toHaveFocus(),
    )
    expect(mirrors.get(group.id)).toMatchObject({ enabled: true })
    expect(screen.queryByText(offerTitle)).toBeNull()
  })

  it('stays away from a group once dismissed there, and only from that one', async () => {
    const porto = portoWeekend()
    const flat = portoWeekend({ name: 'Flat' })
    mockApi({ groups: [porto, flat] })
    const first = renderApp(`/groups/${porto.id}`)

    const offer = await screen.findByRole('region', { name: offerTitle })
    fireEvent.click(within(offer).getByRole('button', { name: 'Dismiss' }))
    expect(screen.queryByText(offerTitle)).toBeNull()
    expect(
      screen.getByRole('button', { name: 'More actions for Porto weekend' }),
    ).toHaveFocus()
    first.unmount()

    const other = renderApp(`/groups/${flat.id}`)
    expect(
      await screen.findByRole('region', { name: offerTitle }),
    ).toBeInTheDocument()
    other.unmount()

    renderApp(`/groups/${porto.id}`)
    // The dialog has read whether it is on, as the offer does, and the menu still opens it.
    const dialog = await openMirrorDialog()
    await within(dialog).findByText(/You need an account of your own/)
    expect(screen.queryByText(offerTitle)).toBeNull()
  })

  it('is not made to someone who has it on, nor again to who turns it off', async () => {
    const group = portoWeekend()
    const checking = testAccount({ name: 'Everyday checking' })
    const { mirrors } = mockApi({ groups: [group], accounts: [checking] })
    mirrors.set(group.id, { enabled: true, accountId: checking.id })
    renderApp(`/groups/${group.id}`)

    const dialog = await openMirrorDialog()
    expect(await within(dialog).findByText(/It is on/)).toBeInTheDocument()
    expect(screen.queryByText(offerTitle)).toBeNull()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Turn off' }))
    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(mirrors.get(group.id)).toMatchObject({ enabled: false })
    expect(screen.queryByText(offerTitle)).toBeNull()
  })

  it('is not made in an archived group', async () => {
    const group = portoWeekend({ archived: true })
    mockApi({ groups: [group] })
    renderApp(`/groups/${group.id}`)

    const dialog = await openMirrorDialog()
    await within(dialog).findByText(/You need an account of your own/)
    expect(screen.queryByText(offerTitle)).toBeNull()
  })
})
