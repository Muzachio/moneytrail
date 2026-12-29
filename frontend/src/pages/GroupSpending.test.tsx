import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { testExpense } from '@/demo/api/fakeGroupExpenses'
import { testGroup, testMember } from '@/demo/api/fakeGroups'
import { mockApi, testUser } from '@/test/mockApi'
import { renderApp } from '@/test/renderApp'

const me = testMember({ userId: testUser.id, name: testUser.name })
const joao = testMember({
  userId: '0199f0a3-0000-7000-8000-000000000003',
  name: 'João',
})
const both = [me, joao].map(({ userId }) => ({ userId }))

/**
 * A couple's home: rent €900.00 and groceries €60.00 in November, half each, and a dinner of
 * €40.00 in September that João paid only for himself.
 */
function home() {
  const group = testGroup({ name: 'Home', members: [me, joao] })
  const expenses = [
    testExpense(group.id, {
      description: 'Rent',
      amount: 90000,
      paidBy: me.userId,
      members: both,
      category: 'rent',
      occurredOn: '2026-11-03',
    }),
    testExpense(group.id, {
      description: 'Supermarket',
      amount: 6000,
      paidBy: joao.userId,
      members: both,
      category: 'groceries',
      occurredOn: '2026-11-10',
    }),
    testExpense(group.id, {
      description: 'Dinner',
      amount: 4000,
      paidBy: joao.userId,
      members: [{ userId: joao.userId }],
      category: 'restaurants',
      occurredOn: '2026-09-12',
    }),
  ]
  return { group, expenses }
}

function spendingSection() {
  return screen.getByRole('region', { name: 'Spending' })
}

function rows(table: HTMLElement) {
  return within(table)
    .getAllByRole('row')
    .slice(1)
    .map((row) =>
      [...row.querySelectorAll('th, td')].map((cell) =>
        cell.textContent?.replace(/\s+/g, ' '),
      ),
    )
}

describe("a group's spending", () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({
      now: Date.parse('2026-11-16T12:00:00Z'),
      toFake: ['Date'],
    })
  })

  afterEach(async () => {
    vi.useRealTimers()
    await act(() => i18n.changeLanguage('en'))
  })

  it("shows this month's spending by category, largest first, with your share", async () => {
    const { group, expenses } = home()
    mockApi({ groups: [group], groupExpenses: expenses })
    renderApp(`/groups/${group.id}`)

    const table = await within(
      await screen.findByRole('region', { name: 'Spending' }),
    ).findByRole('table', { name: 'Spending by category, November 2026' })
    expect(rows(table)).toEqual([
      ['Rent', '€900.00', '€450.00'],
      ['Groceries', '€60.00', '€30.00'],
    ])
    expect(
      within(spendingSection()).getByText('€960.00 spent · your share €480.00'),
    ).toBeInTheDocument()
  })

  it('moves between months, and has nothing in a month without expenses', async () => {
    const { group, expenses } = home()
    mockApi({ groups: [group], groupExpenses: expenses })
    renderApp(`/groups/${group.id}`)

    const section = await screen.findByRole('region', { name: 'Spending' })
    // This month is the last one there is.
    expect(
      within(section).getByRole('button', { name: 'Next month' }),
    ).toBeDisabled()
    fireEvent.click(
      within(section).getByRole('button', { name: 'Previous month' }),
    )
    expect(
      await within(section).findByText('Nothing spent in October 2026.'),
    ).toBeInTheDocument()
    fireEvent.click(
      within(section).getByRole('button', { name: 'Previous month' }),
    )
    const table = await within(section).findByRole('table', {
      name: 'Spending by category, September 2026',
    })
    expect(rows(table)).toEqual([['Restaurants', '€40.00', '€0.00']])
  })

  it('shows everything since the group began, by category and by month', async () => {
    const { group, expenses } = home()
    mockApi({ groups: [group], groupExpenses: expenses })
    renderApp(`/groups/${group.id}`)

    const section = await screen.findByRole('region', { name: 'Spending' })
    const allTime = within(section).getByRole('button', { name: 'All time' })
    fireEvent.click(allTime)
    expect(allTime).toHaveAttribute('aria-pressed', 'true')

    const byCategory = await within(section).findByRole('table', {
      name: 'Spending by category, All time',
    })
    expect(rows(byCategory)).toEqual([
      ['Rent', '€900.00', '€450.00'],
      ['Groceries', '€60.00', '€30.00'],
      ['Restaurants', '€40.00', '€0.00'],
    ])
    // Newest first, the month with no expenses at zero.
    expect(
      rows(within(section).getByRole('table', { name: 'By month' })),
    ).toEqual([
      ['November 2026', '€960.00', '€480.00'],
      ['October 2026', '€0.00', '€0.00'],
      ['September 2026', '€40.00', '€0.00'],
    ])

    // Back to the month it showed.
    fireEvent.click(allTime)
    expect(
      await within(section).findByRole('table', {
        name: 'Spending by category, November 2026',
      }),
    ).toBeInTheDocument()
  })

  it('speaks Portuguese', async () => {
    await act(() => i18n.changeLanguage('pt-PT'))
    const { group, expenses } = home()
    mockApi({ groups: [group], groupExpenses: expenses })
    renderApp(`/groups/${group.id}`)

    const section = await screen.findByRole('region', { name: 'Gastos' })
    const table = await within(section).findByRole('table', {
      name: 'Gastos por categoria, novembro de 2026',
    })
    expect(rows(table)).toEqual([
      ['Renda', '900,00 €', '450,00 €'],
      ['Supermercado', '60,00 €', '30,00 €'],
    ])
    expect(
      within(section).getByText('960,00 € gastos · a tua parte 480,00 €'),
    ).toBeInTheDocument()
  })

  it('says when the spending could not be loaded', async () => {
    const { group, expenses } = home()
    const { get } = mockApi({ groups: [group], groupExpenses: expenses })
    const answer = get.getMockImplementation()!
    get.mockImplementation(((path: string, init: unknown) =>
      path === '/v1/groups/{id}/spending'
        ? Promise.reject(new TypeError('Failed to fetch'))
        : (answer as unknown as (path: string, init: unknown) => unknown)(
            path,
            init,
          )) as never)
    renderApp(`/groups/${group.id}`)

    await waitFor(() =>
      expect(
        within(spendingSection()).getByText(
          'The spending could not be loaded.',
        ),
      ).toBeInTheDocument(),
    )
  })
})
