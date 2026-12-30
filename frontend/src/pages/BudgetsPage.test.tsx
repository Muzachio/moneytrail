import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { octoberBudgets } from '@/test/budgets'
import { euros, mockApi, testCategory } from '@/test/mockApi'
import { OCTOBER_25 } from '@/test/october'
import { onPhone } from '@/test/phone'
import { renderApp } from '@/test/renderApp'

const networkError = new TypeError('Failed to fetch')

function region(name: string) {
  return screen.getByRole('region', { name })
}

function rows(name: string) {
  return within(region(name))
    .getAllByRole('listitem')
    .map((item) => item.textContent)
}

const dialog = (name: string) => screen.findByRole('dialog', { name })

function typeLimit(value: string) {
  fireEvent.change(screen.getByLabelText('Monthly limit'), {
    target: { value },
  })
}

describe('BudgetsPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  async function open(data = octoberBudgets(), path = '/budgets') {
    const api = mockApi(data)
    const rendered = renderApp(path)
    await screen.findByRole('region', { name: 'By category' })
    return { ...data, ...api, ...rendered }
  }

  describe('the month', () => {
    it('is in the navigation, between the transactions and the groups', async () => {
      await open()

      const nav = screen.getByRole('navigation', { name: 'Main' })
      expect(
        within(nav)
          .getAllByRole('link')
          .map((link) => link.textContent),
      ).toEqual(['Summary', 'Accounts', 'Transactions', 'Budgets', 'Groups'])
      expect(
        within(nav).getByRole('link', { name: 'Budgets' }),
      ).toHaveAttribute('aria-current', 'page')
    })

    it('adds up what the budgets used, and how many need attention', async () => {
      await open()

      const total = region('Spent in categories with a budget')
      expect(total).toHaveTextContent('€149.42 of €188.00')
      expect(total).toHaveTextContent('1 over')
      expect(total).toHaveTextContent('1 at the limit')
      expect(total).toHaveTextContent('1 near the limit')
      // Today, the 25th, is one of the seven.
      expect(total).toHaveTextContent('79% used, with 7 days of October to go')
    })

    it('lists each category with its spending, its limit and what is left, the most used first', async () => {
      await open()

      expect(rows('By category')).toEqual([
        'FoodOver budget€14.42 over€94.42 of €80.00118%',
        'TransportLimit reached€0.00 left€40.00 of €40.00100%',
        'LeisureReached 80%€3.00 left€15.00 of €18.0083%',
        'Health€50.00 left€0.00 of €50.000%',
      ])
    })

    it('marks only what went over in orange', async () => {
      await open()

      expect(screen.getByText('€14.42 over')).toHaveClass('text-over-text')
      expect(screen.getByText('€0.00 left')).not.toHaveClass('text-over-text')
      const [food, transport, , health] = within(
        region('By category'),
      ).getAllByRole('listitem')
      // The bar is full and no wider, and nothing spent draws nothing.
      expect(food.querySelector('.bg-over')).toHaveStyle({ width: '100%' })
      expect(transport.querySelector('.bg-over')).toBeNull()
      expect(transport.querySelector('.bg-spending')).toHaveStyle({
        width: '100%',
      })
      expect(health.querySelector('.bg-spending')).toBeNull()
    })

    it('lists the expense categories without a budget, archived ones left out', async () => {
      const data = octoberBudgets()
      data.categories.push(
        testCategory('EXPENSE', { name: 'Pilates classes' }),
        testCategory('EXPENSE', { name: 'Old hobby', archived: true }),
      )
      data.budgets = data.budgets.slice(1)
      await open(data)

      expect(region('No budget yet')).toHaveTextContent('Spent in October')
      // The most spent first, then in the API's order.
      expect(rows('No budget yet')).toEqual([
        'Food€94.42Set',
        'Housing€0.00Set',
        'Bills€0.00Set',
        'Shopping€0.00Set',
        'Other€0.00Set',
        'Pilates classes€0.00Set',
      ])
    })

    it('shows a past month as it was, with nothing to change in it', async () => {
      const { router } = await open()

      fireEvent.click(screen.getByRole('button', { name: 'Previous month' }))

      await waitFor(() =>
        expect(region('Spent in categories with a budget')).toHaveTextContent(
          '€0.00 of €188.000% used',
        ),
      )
      expect(router.state.location.search).toBe('?month=2026-09')
      expect(region('By category')).toHaveTextContent(
        'A past month keeps the limits it had.',
      )
      expect(
        screen.queryByRole('button', { name: /^(Change|Set)/ }),
      ).not.toBeInTheDocument()
      expect(
        screen.queryByRole('region', { name: 'No budget yet' }),
      ).not.toBeInTheDocument()

      fireEvent.click(screen.getByRole('button', { name: 'Previous month' }))
      expect(
        await screen.findByRole('region', {
          name: 'No budgets in August 2026',
        }),
      ).toBeVisible()
    })

    it("opens at the API's month, whatever this device's calendar says", async () => {
      // Half past midnight in Lisbon, an hour ahead in summer of the UTC that CI runs in.
      vi.setSystemTime(new Date('2026-08-31T23:30:00Z'))
      mockApi(octoberBudgets())
      renderApp('/budgets')

      expect(await screen.findByText('September 2026')).toBeVisible()
      expect(
        await screen.findByText(/with 30 days of September to go/),
      ).toBeVisible()
    })

    it('is in Portuguese for Portuguese readers', async () => {
      await act(() => i18n.changeLanguage('pt-PT'))
      mockApi(octoberBudgets())
      renderApp('/budgets')

      const list = await screen.findByRole('region', { name: 'Por categoria' })
      const [food] = within(list).getAllByRole('listitem')
      expect(food.textContent.replace(/\s/g, ' ')).toBe(
        'AlimentaçãoUltrapassado14,42 € a mais94,42 € de 80,00 €118%',
      )
      expect(
        screen.getByRole('button', {
          name: 'Alterar o orçamento de Alimentação',
        }),
      ).toBeVisible()
    })
  })

  describe('setting limits', () => {
    it('gives a category its first limit, from this month on', async () => {
      const { put, category } = await open()

      fireEvent.click(
        screen.getByRole('button', { name: 'Set a budget for Bills' }),
      )
      const form = await dialog('Budget for Bills')
      expect(form).toHaveTextContent(
        'From October 2026 on. Earlier months keep the limit they had.',
      )
      expect(form).toHaveTextContent('Spent on Bills in October so far: €0.00')
      expect(
        within(form).queryByRole('button', { name: 'Remove budget' }),
      ).not.toBeInTheDocument()
      typeLimit('120.50')
      fireEvent.click(within(form).getByRole('button', { name: 'Save' }))

      await waitFor(() => expect(form).not.toBeInTheDocument())
      expect(put).toHaveBeenCalledExactlyOnceWith('/v1/budgets/{categoryId}', {
        params: { path: { categoryId: category('bills').id } },
        body: { limit: euros(12050) },
      })
      expect(rows('By category')).toContain(
        'Bills€120.50 left€0.00 of €120.500%',
      )
      expect(rows('No budget yet').join()).not.toContain('Bills')
      // Its button is gone, so the focus goes to the top of the page instead of nowhere.
      expect(
        screen.getByRole('heading', { level: 1, name: 'Budgets' }),
      ).toHaveFocus()
    })

    it('changes a limit, starting from the one it has', async () => {
      await open()
      const change = screen.getByRole('button', {
        name: 'Change the Food budget',
      })

      fireEvent.click(change)
      const form = await dialog('Budget for Food')
      expect(screen.getByLabelText('Monthly limit')).toHaveValue('80.00')
      typeLimit('100')
      fireEvent.click(within(form).getByRole('button', { name: 'Save' }))

      await waitFor(() => expect(form).not.toBeInTheDocument())
      expect(rows('By category')).toContain(
        'FoodReached 80%€5.58 left€94.42 of €100.0094%',
      )
      expect(change).toHaveFocus()

      // September keeps the limit it had.
      fireEvent.click(screen.getByRole('button', { name: 'Previous month' }))
      await waitFor(() =>
        expect(rows('By category')).toContain(
          'Food€80.00 left€0.00 of €80.000%',
        ),
      )
    })

    it('removes one', async () => {
      const { remove, category } = await open()

      fireEvent.click(
        screen.getByRole('button', { name: 'Change the Food budget' }),
      )
      const form = await dialog('Budget for Food')
      fireEvent.click(
        within(form).getByRole('button', { name: 'Remove budget' }),
      )

      await waitFor(() => expect(form).not.toBeInTheDocument())
      expect(remove).toHaveBeenCalledExactlyOnceWith(
        '/v1/budgets/{categoryId}',
        { params: { path: { categoryId: category('food').id } } },
      )
      expect(rows('No budget yet')).toContain('Food€94.42Set')
    })

    it.each([
      ['', 'Enter an amount.'],
      ['0', 'Enter an amount above zero.'],
      ['12.345', 'Use at most 2 decimal places.'],
    ])('asks for an amount instead of “%s”', async (typed, message) => {
      const { put } = await open()
      fireEvent.click(
        screen.getByRole('button', { name: 'Set a budget for Bills' }),
      )
      const form = await dialog('Budget for Bills')
      typeLimit(typed)
      fireEvent.click(within(form).getByRole('button', { name: 'Save' }))

      expect(await within(form).findByRole('alert')).toHaveTextContent(message)
      expect(put).not.toHaveBeenCalled()
    })

    it('says when it could not be saved, and saves on the next try', async () => {
      const { put } = await open()
      put.mockRejectedValueOnce(networkError)
      fireEvent.click(
        screen.getByRole('button', { name: 'Set a budget for Bills' }),
      )
      const form = await dialog('Budget for Bills')
      typeLimit('120')
      const save = within(form).getByRole('button', { name: 'Save' })
      fireEvent.click(save)

      expect(await within(form).findByRole('alert')).toHaveTextContent(
        'Could not reach MoneyTrail.',
      )
      fireEvent.click(save)
      await waitFor(() => expect(form).not.toBeInTheDocument())
    })

    it('only removes the limit of an archived category', async () => {
      const data = octoberBudgets()
      data.category('food').archived = true
      await open(data)

      fireEvent.click(
        screen.getByRole('button', { name: 'Change the Food budget' }),
      )
      const form = await dialog('Budget for Food')
      expect(form).toHaveTextContent('This category is archived')
      expect(
        within(form).queryByLabelText('Monthly limit'),
      ).not.toBeInTheDocument()
      fireEvent.click(
        within(form).getByRole('button', { name: 'Remove budget' }),
      )

      await waitFor(() => expect(form).not.toBeInTheDocument())
      expect(rows('By category').join()).not.toContain('Food')
    })
  })

  describe('while loading, on errors and before the first budget', () => {
    /** Answers everything but the budgets, which get `answer`. Returns how to go back to normal. */
    function budgetsAnswer(answer: () => Promise<unknown>) {
      const { get } = mockApi(octoberBudgets())
      const real = get.getMockImplementation()!
      const realAnswer = real as unknown as (
        path: string,
        init: unknown,
      ) => Promise<unknown>
      get.mockImplementation(((path: string, init: unknown) =>
        path === '/v1/budgets' ? answer() : realAnswer(path, init)) as never)
      return () => void get.mockImplementation(real)
    }

    it('says it is loading until the budgets arrive', async () => {
      budgetsAnswer(() => new Promise(() => {}))
      renderApp('/budgets')

      expect(await screen.findByText('Loading your budgets…')).toBeVisible()
      expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    })

    it('says when the budgets could not load, and tries again', async () => {
      const restore = budgetsAnswer(() => Promise.reject(networkError))
      renderApp('/budgets')

      const alert = await screen.findByText('Could not load your budgets.')
      restore()
      fireEvent.click(
        within(alert.parentElement!).getByRole('button', { name: 'Try again' }),
      )

      expect(
        await screen.findByRole('region', { name: 'By category' }),
      ).toBeVisible()
    })

    it('says what budgets are for, with the categories to start with', async () => {
      mockApi({ ...octoberBudgets(), budgets: [] })
      renderApp('/budgets')

      expect(
        await screen.findByRole('region', { name: 'No budgets yet' }),
      ).toHaveTextContent('Set a monthly limit for a category')
      expect(rows('No budget yet')).toHaveLength(8)
      expect(
        screen.queryByRole('region', { name: 'By category' }),
      ).not.toBeInTheDocument()
    })

    it('has the same on a phone, notifications last', async () => {
      onPhone()
      await open()

      expect(
        screen
          .getAllByRole('region')
          .map((section) => within(section).getByRole('heading').textContent),
      ).toEqual([
        'Spent in categories with a budget',
        'By category',
        'No budget yet',
        'Notifications on this device',
      ])
    })
  })
})
