import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import {
  type TestGroupCategory,
  testExpense,
} from '@/demo/api/fakeGroupExpenses'
import { testGroup, testMember } from '@/demo/api/fakeGroups'
import { mockApi, testUser } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

const me = testMember({ userId: testUser.id, name: testUser.name })
const rita = testMember({
  userId: '0199f0a1-0000-7000-8000-000000000001',
  name: 'Rita',
})
const both = [rita, me].map(({ userId }) => ({ userId }))

const group = testGroup({ name: 'Lisbon flat', members: [rita, me] })

function category(
  overrides: Partial<TestGroupCategory> & { name: string },
): TestGroupCategory {
  return {
    id: crypto.randomUUID(),
    groupId: group.id,
    icon: 'tag',
    archived: false,
    ...overrides,
  }
}

type Sent = [path: string, init: { body: Record<string, unknown> }]

function sent(post: ReturnType<typeof mockApi>['post'], path: string) {
  return (post.mock.calls as unknown as Sent[]).filter(
    ([sentPath]) => sentPath === path,
  )
}

function fill(dialog: HTMLElement, label: string | RegExp, value: string) {
  fireEvent.change(within(dialog).getByLabelText(label), {
    target: { value },
  })
}

/** Radix opens its menus on pointerdown, which jsdom does not send with a click; Enter works. */
function openMenu(button: HTMLElement) {
  fireEvent.keyDown(button, { key: 'Enter' })
}

async function openNewExpense() {
  const [button] = await screen.findAllByRole('button', { name: 'Add expense' })
  fireEvent.click(button)
  return screen.findByRole('dialog', { name: 'New group expense' })
}

/** Fills in a €10.00 expense split equally by both, ready to save once a category is picked. */
function fillExpense(dialog: HTMLElement, description: string) {
  fill(dialog, 'Amount', '10')
  fill(dialog, 'Description', description)
}

async function addCategoryFromDialog(dialog: HTMLElement, name: string) {
  fireEvent.click(within(dialog).getByRole('button', { name: 'New category' }))
  const named = await screen.findByRole('dialog', {
    name: 'New group category',
  })
  fill(named, 'Name', name)
  fireEvent.click(within(named).getByRole('button', { name: 'Add category' }))
  return named
}

describe('group categories', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({
      now: Date.parse('2026-11-30T12:00:00Z'),
      toFake: ['Date'],
    })
  })

  afterEach(async () => {
    vi.useRealTimers()
    await act(() => i18n.changeLanguage('en'))
  })

  it('offers the default categories first and every other one the app knows behind More', async () => {
    const { post } = mockApi({ groups: [group] })
    renderApp(`/groups/${group.id}`)
    const dialog = await openNewExpense()

    for (const name of ['Housing', 'Food', 'Transport', 'Other']) {
      expect(within(dialog).getByRole('radio', { name })).toBeVisible()
    }
    expect(
      within(dialog).queryByRole('radio', { name: 'Groceries' }),
    ).toBeNull()
    const more = within(dialog).getByRole('button', { name: 'More' })
    expect(more).toHaveAttribute('aria-expanded', 'false')

    // The first More adds the six groups use most: 14 in all.
    fireEvent.click(more)

    expect(more).toHaveAttribute('aria-expanded', 'true')
    for (const name of [
      'Groceries',
      'Restaurants',
      'Rent',
      'Electricity',
      'Travel',
    ]) {
      expect(within(dialog).getByRole('radio', { name })).toBeVisible()
    }
    expect(within(dialog).queryByRole('radio', { name: 'Taxes' })).toBeNull()

    // The second shows the rest, and the button then closes them all.
    fireEvent.click(within(dialog).getByRole('button', { name: 'More' }))

    for (const name of ['Water', 'Insurance', 'Pets', 'Taxes']) {
      expect(within(dialog).getByRole('radio', { name })).toBeVisible()
    }
    expect(within(dialog).getByRole('button', { name: 'Fewer' })).toBeVisible()
    fillExpense(dialog, 'Weekly shop')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Groceries' }))
    // Closing the list keeps the picked one in sight.
    fireEvent.click(within(dialog).getByRole('button', { name: 'Fewer' }))
    expect(
      within(dialog).getByRole('radio', { name: 'Groceries' }),
    ).toBeChecked()
    expect(within(dialog).queryByRole('radio', { name: 'Rent' })).toBeNull()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    const [[, init]] = sent(post, '/v1/groups/{id}/expenses')
    expect(init.body.category).toBe('groceries')
    expect(init.body).not.toHaveProperty('groupCategoryId')
    const link = await screen.findByRole('link', { name: /Weekly shop/ })
    expect(link).toHaveTextContent('Groceries')
    expect(link.querySelector('svg')).toHaveClass('lucide-shopping-cart')
  })

  it("records an expense in one of the group's own categories, never an archived one", async () => {
    const culture = category({ name: 'Culture', icon: 'ticket' })
    const wedding = category({ name: 'Wedding', archived: true })
    const { post } = mockApi({
      groups: [group],
      groupCategories: [culture, wedding],
    })
    renderApp(`/groups/${group.id}`)
    const dialog = await openNewExpense()

    expect(
      await within(dialog).findByRole('radio', { name: 'Culture' }),
    ).toBeVisible()
    expect(within(dialog).queryByRole('radio', { name: /Wedding/ })).toBeNull()
    fillExpense(dialog, 'Museum')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Culture' }))
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    const [[, init]] = sent(post, '/v1/groups/{id}/expenses')
    expect(init.body.groupCategoryId).toBe(culture.id)
    expect(init.body).not.toHaveProperty('category')
    const link = await screen.findByRole('link', { name: /Museum/ })
    expect(link).toHaveTextContent('Culture')
    expect(link.querySelector('svg')).toHaveClass('lucide-ticket')

    fireEvent.click(link)
    const sheet = await screen.findByRole('dialog', { name: 'Museum' })
    expect(within(sheet).getByText(/^Culture · You/)).toBeVisible()
  })

  it('creates a category from the dialog and picks it', async () => {
    const { post } = mockApi({ groups: [group] })
    renderApp(`/groups/${group.id}`)
    const dialog = await openNewExpense()
    fillExpense(dialog, 'Concert')

    await addCategoryFromDialog(dialog, '  Theatre ')

    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'New group category' }),
      ).toBeNull(),
    )
    expect(
      await within(dialog).findByRole('radio', { name: 'Theatre' }),
    ).toBeChecked()
    const [[, created]] = sent(post, '/v1/groups/{id}/categories')
    expect(created.body).toEqual({ name: 'Theatre', icon: 'tag' })

    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'New group expense' }),
      ).toBeNull(),
    )
    const [[, init]] = sent(post, '/v1/groups/{id}/expenses')
    expect(init.body.groupCategoryId).toEqual(expect.any(String))
  })

  it('picks the category the app knows when its name is typed, without making one', async () => {
    const { post } = mockApi({ groups: [group] })
    renderApp(`/groups/${group.id}`)
    await act(() => i18n.changeLanguage('pt-PT'))
    const [button] = await screen.findAllByRole('button', {
      name: 'Adicionar despesa',
    })
    fireEvent.click(button)
    const dialog = await screen.findByRole('dialog', {
      name: 'Nova despesa do grupo',
    })

    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Nova categoria' }),
    )
    const named = await screen.findByRole('dialog', {
      name: 'Nova categoria do grupo',
    })
    fill(named, 'Nome', 'supermercado')
    fireEvent.click(
      within(named).getByRole('button', { name: 'Adicionar categoria' }),
    )

    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'Nova categoria do grupo' }),
      ).toBeNull(),
    )
    expect(
      within(dialog).getByRole('radio', { name: 'Supermercado' }),
    ).toBeChecked()
    expect(sent(post, '/v1/groups/{id}/categories')).toHaveLength(0)
  })

  it('says when the group already has the name', async () => {
    mockApi({
      groups: [group],
      groupCategories: [category({ name: 'Culture' })],
    })
    renderApp(`/groups/${group.id}`)
    const dialog = await openNewExpense()

    const named = await addCategoryFromDialog(dialog, 'culture')

    expect(
      await within(named).findByText(
        'This group already has a category with this name.',
      ),
    ).toBeVisible()
  })

  it('keeps the archived category of an expense when it is edited', async () => {
    const wedding = category({ name: 'Wedding', icon: 'gift', archived: true })
    const expense = testExpense(group.id, {
      description: 'Flowers',
      amount: 4000,
      paidBy: me.userId,
      members: both,
      groupCategory: wedding,
    })
    const { post } = mockApi({
      groups: [group],
      groupCategories: [wedding],
      groupExpenses: [expense],
    })
    renderApp(`/groups/${group.id}/expenses/${expense.id}`)
    const sheet = await screen.findByRole('dialog', { name: 'Flowers' })
    fireEvent.click(within(sheet).getByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'Edit group expense',
    })

    expect(
      await within(dialog).findByRole('radio', { name: 'Wedding (archived)' }),
    ).toBeChecked()
    fill(dialog, 'Amount', '45')
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Save changes' }),
    )

    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'Edit group expense' }),
      ).toBeNull(),
    )
    const [[, init]] = sent(
      post,
      '/v1/groups/{id}/expenses/{expenseId}/reverse',
    )
    expect(
      (init.body as { replacement: Record<string, unknown> }).replacement
        .groupCategoryId,
    ).toBe(wedding.id)
  })

  it("adds, edits, archives and restores the group's own categories from its menu", async () => {
    const culture = category({ name: 'Culture' })
    const { patch } = mockApi({ groups: [group], groupCategories: [culture] })
    renderApp(`/groups/${group.id}`)
    openMenu(
      await screen.findByRole('button', {
        name: 'More actions for Lisbon flat',
      }),
    )
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Categories' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'Group categories',
    })
    expect(await within(dialog).findByText('Culture')).toBeVisible()

    fireEvent.click(
      within(dialog).getByRole('button', { name: 'New group category' }),
    )
    const adding = await screen.findByRole('dialog', {
      name: 'New group category',
    })
    fill(adding, 'Name', 'Wedding')
    fireEvent.click(
      within(adding).getByRole('button', { name: 'Add category' }),
    )
    expect(await within(dialog).findByText('Wedding')).toBeVisible()

    openMenu(
      within(dialog).getByRole('button', { name: 'More actions for Culture' }),
    )
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Edit' }))
    const editing = await screen.findByRole('dialog', { name: 'Edit category' })
    fill(editing, 'Name', 'Museums')
    fireEvent.click(
      within(within(editing).getByRole('group', { name: 'Icon' })).getByRole(
        'radio',
        { name: 'Public building' },
      ),
    )
    fireEvent.click(within(editing).getByRole('button', { name: 'Save' }))
    expect(await within(dialog).findByText('Museums')).toBeVisible()
    expect(patch).toHaveBeenCalledWith(
      '/v1/groups/{id}/categories/{categoryId}',
      expect.objectContaining({ body: { name: 'Museums', icon: 'landmark' } }),
    )

    openMenu(
      within(dialog).getByRole('button', { name: 'More actions for Museums' }),
    )
    fireEvent.click(await screen.findByRole('menuitem', { name: /Archive/ }))
    fireEvent.click(
      await within(dialog).findByRole('button', {
        name: 'Archived categories (1)',
      }),
    )
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Restore Museums' }),
    )
    await waitFor(() =>
      expect(
        within(dialog).queryByRole('button', { name: /Archived categories/ }),
      ).toBeNull(),
    )
  })

  it("speaks European Portuguese, and keeps the group's own names as typed", async () => {
    mockApi({
      groups: [group],
      groupCategories: [category({ name: 'Culture' })],
    })
    renderApp(`/groups/${group.id}`)
    await act(() => i18n.changeLanguage('pt-PT'))
    const [button] = await screen.findAllByRole('button', {
      name: 'Adicionar despesa',
    })
    fireEvent.click(button)
    const dialog = await screen.findByRole('dialog', {
      name: 'Nova despesa do grupo',
    })

    expect(
      within(dialog).getByRole('radio', { name: 'Alimentação' }),
    ).toBeVisible()
    expect(
      await within(dialog).findByRole('radio', { name: 'Culture' }),
    ).toBeVisible()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Mais' }))
    expect(
      within(dialog).getByRole('radio', { name: 'Supermercado' }),
    ).toBeVisible()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Mais' }))
    expect(
      within(dialog).getByRole('radio', { name: 'Impostos' }),
    ).toBeVisible()
    expect(within(dialog).getByRole('button', { name: 'Menos' })).toBeVisible()
  })
})
