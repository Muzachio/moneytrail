import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { octoberBudgets } from '@/test/budgets'
import {
  euros,
  mockApi,
  testAccount,
  testCategory,
  testTransaction,
} from '@/test/mockApi'
import { OCTOBER_25, october } from '@/test/october'
import { onPhone } from '@/test/phone'
import { renderApp } from '@/test/renderApp'

// Intl separates Portuguese amounts and the euro sign with a no-break space (U+00A0).
const NBSP = ' '

function region(name: string | RegExp) {
  return screen.getByRole('region', { name })
}

/** The text of each item of the list in `container`. */
function items(container: HTMLElement) {
  return within(container)
    .getAllByRole('listitem')
    .map((item) => item.textContent)
}

type Query = { from: string; to: string; groupBy: string }

/** What the in-memory API answers, to answer the same around a request a test holds or fails. */
function realApi(get: ReturnType<typeof mockApi>['get']) {
  return get.getMockImplementation() as unknown as (
    path: string,
    init: unknown,
  ) => Promise<unknown>
}

/** The query of every `GET /v1/reports/income-allocation` sent so far. */
function allocationQueries(get: ReturnType<typeof mockApi>['get']) {
  type Call = [string, { params: { query: Omit<Query, 'groupBy'> } }]
  return (get.mock.calls as unknown as Call[])
    .filter(([path]) => path === '/v1/reports/income-allocation')
    .map(([, init]) => init.params.query)
}

/** The query of every `GET /v1/reports/spending` sent so far. */
function reportQueries(get: ReturnType<typeof mockApi>['get']) {
  type Call = [string, { params: { query: Query } }]
  return (get.mock.calls as unknown as Call[])
    .filter(([path]) => path === '/v1/reports/spending')
    .map(([, init]) => init.params.query)
}

/**
 * The design canvas' October, with a September before it: the salary and the rent, so that the
 * trend has two months to show.
 */
function data() {
  const month = october()
  const earlier = (
    description: string,
    day: string,
    key: string,
    amountMinor: number,
    type: 'EXPENSE' | 'INCOME' = 'EXPENSE',
  ) =>
    testTransaction({
      type,
      description,
      occurredOn: day,
      recordedAt: `${day}T09:00:00Z`,
      categoryId: month.category(key).id,
      accountId: month.checking.id,
      amount: euros(amountMinor),
    })
  return {
    ...month,
    transactions: [
      earlier('Salary', '2026-09-01', 'salary', 185000, 'INCOME'),
      earlier('Rent', '2026-09-02', 'housing', 75000),
      ...month.transactions,
    ],
  }
}

describe('SummaryPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    // Only the date: React Query and waitFor keep real timers.
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  function render(path = '/', seed = data()) {
    const api = mockApi(seed)
    const { unmount } = renderApp(path)
    return { ...seed, ...api, unmount }
  }

  describe('on a wide screen', () => {
    it("shows the month's income, spending and net, transfers left out", async () => {
      render()

      const income = await screen.findByRole('region', { name: 'Income' })
      expect(income).toHaveTextContent('€1,874.99')
      expect(income).toHaveTextContent('1–25 October')
      expect(region('Spending')).toHaveTextContent(
        '€149.428% of income · 9 transactions',
      )
      // Saved is all that was not spent or invested, with the emergency fund's top-up as its
      // detail; shares are of the income, as above.
      expect(items(region('Where the income went'))).toEqual([
        'Spent€149.428%',
        'Saved€1,725.5792%of which in savings €200.00',
      ])
      expect(
        screen.getByText('Where your money went this month.'),
      ).toBeVisible()
    })

    it('asks the reports for this month up to today, and six months for the trend', async () => {
      const { get } = render()

      await screen.findByRole('region', { name: 'Spending by category' })
      expect(reportQueries(get)).toEqual(
        expect.arrayContaining([
          { from: '2026-10-01', to: '2026-10-25', groupBy: 'category' },
          { from: '2026-05-01', to: '2026-10-25', groupBy: 'month' },
        ]),
      )
      expect(allocationQueries(get)).toEqual([
        { from: '2026-10-01', to: '2026-10-25' },
      ])
    })

    it('splits off what was invested, and draws each part as wide as its amount', async () => {
      const seed = data()
      const index = testAccount({ name: 'Index funds', type: 'INVESTMENT' })
      seed.accounts.push(index)
      seed.transactions.push(
        testTransaction({
          type: 'TRANSFER',
          description: 'Index fund',
          occurredOn: '2026-10-24',
          fromAccountId: seed.checking.id,
          toAccountId: index.id,
          amount: euros(55700),
        }),
      )
      render('/', seed)

      const split = await screen.findByRole('region', {
        name: 'Where the income went',
      })
      expect(items(split)).toEqual([
        'Spent€149.428%',
        'Invested€557.0030%',
        'Saved€1,168.5762%of which in savings €200.00',
      ])
      // Each segment grows by its amount in cents: whole numbers, no rounding.
      const segments = [
        ...split.querySelectorAll<HTMLElement>('[aria-hidden] > div'),
      ]
      expect(segments.map((segment) => segment.style.flexGrow)).toEqual([
        '14942',
        '55700',
        '116857',
      ])
    })

    it('shows money taken out of investments as a negative part, and out of savings under saved', async () => {
      const seed = data()
      const index = testAccount({ name: 'Index funds', type: 'INVESTMENT' })
      seed.accounts.push(index)
      seed.transactions.push(
        testTransaction({
          type: 'TRANSFER',
          description: 'From the fund',
          occurredOn: '2026-10-24',
          fromAccountId: seed.emergency.id,
          toAccountId: seed.checking.id,
          amount: euros(50000),
        }),
        testTransaction({
          type: 'TRANSFER',
          description: 'Sold some units',
          occurredOn: '2026-10-24',
          fromAccountId: index.id,
          toAccountId: seed.checking.id,
          amount: euros(10000),
        }),
      )
      render('/', seed)

      const split = await screen.findByRole('region', {
        name: 'Where the income went',
      })
      expect(items(split)).toEqual([
        'Spent€149.428%',
        'Taken from investments−€100.00−5%',
        'Saved€1,825.5797%€300.00 taken from savings',
      ])
      expect(within(split).getByText('−€100.00')).toHaveClass('text-taken-text')
      // The bar draws only the parts above zero.
      expect(split.querySelectorAll('[aria-hidden] > div').length).toBe(2)
    })

    it('says how much of what was invested came from savings, and leaves it out of saved and the bar', async () => {
      const seed = data()
      const index = testAccount({ name: 'Index funds', type: 'INVESTMENT' })
      seed.accounts.push(index)
      seed.transactions.push(
        testTransaction({
          type: 'TRANSFER',
          description: 'Savings into the fund',
          occurredOn: '2026-10-24',
          fromAccountId: seed.emergency.id,
          toAccountId: index.id,
          amount: euros(320000),
        }),
      )
      render('/', seed)

      const split = await screen.findByRole('region', {
        name: 'Where the income went',
      })
      // The emergency fund got €200.00 the same month, so it lost €3,000.00 of the €3,200.00.
      expect(items(split)).toEqual([
        'Spent€149.428%',
        'Invested€3,200.00€3,000.00 came from savings',
        'Saved€1,525.5781%',
      ])
      const segments = [
        ...split.querySelectorAll<HTMLElement>('[aria-hidden] > div'),
      ]
      expect(segments.map((segment) => segment.style.flexGrow)).toEqual([
        '14942',
        '20000',
        '152557',
      ])
    })

    it('says how much of what was taken out of investments went to savings', async () => {
      const seed = data()
      const index = testAccount({ name: 'Index funds', type: 'INVESTMENT' })
      seed.accounts.push(index)
      seed.transactions.push(
        testTransaction({
          type: 'TRANSFER',
          description: 'Fund into savings',
          occurredOn: '2026-10-24',
          fromAccountId: index.id,
          toAccountId: seed.emergency.id,
          amount: euros(60000),
        }),
      )
      render('/', seed)

      const split = await screen.findByRole('region', {
        name: 'Where the income went',
      })
      expect(items(split)).toEqual([
        'Spent€149.428%',
        'Taken from investments−€600.00€600.00 went to savings',
        'Saved€1,725.5792%of which in savings €200.00',
      ])
    })

    it("lists the month's spending by category, largest first, with each share", async () => {
      render()

      const categories = await screen.findByRole('region', {
        name: 'Spending by category',
      })
      expect(categories).toHaveTextContent('1–25 October · €149.42 in total')
      // The shares are rounded half up and still add up to 100%.
      expect(items(categories)).toEqual([
        'Food€94.42, 63% of spending',
        'Transport€40.00, 27% of spending',
        'Leisure€15.00, 10% of spending',
      ])
      expect(
        within(categories).getByRole('link', { name: 'See transactions' }),
      ).toHaveAttribute('href', '/transactions')
    })

    it("draws each category with the icon the API gives it, and the person's own with the one picked for it", async () => {
      const seed = data()
      const pets = testCategory('EXPENSE', { name: 'Pets', icon: 'paw-print' })
      seed.categories.push(pets)
      seed.transactions.push(
        testTransaction({
          description: 'Cat food',
          occurredOn: '2026-10-25',
          recordedAt: '2026-10-25T20:00:00Z',
          categoryId: pets.id,
          accountId: seed.checking.id,
          amount: euros(1200),
        }),
      )
      render('/', seed)

      const categories = await screen.findByRole('region', {
        name: 'Spending by category',
      })
      const drawn = (container: HTMLElement, text: string) =>
        within(container).getByText(text).closest('li')!.querySelector('svg')
      expect(drawn(categories, 'Pets')).toHaveClass('lucide-paw-print')
      expect(drawn(categories, 'Food')).toHaveClass('lucide-utensils')
      const recent = region('Recent transactions')
      expect(drawn(recent, 'Cat food')).toHaveClass('lucide-paw-print')
      expect(drawn(recent, 'Brunch')).toHaveClass('lucide-utensils')
    })

    it('shows the six-month trend with a table that says it in words', async () => {
      render()

      const trend = await screen.findByRole('region', { name: 'Last 6 months' })
      // The chart's legend names each colour and gives the month in view in text.
      expect(trend).toHaveTextContent(
        'October 2026 · to dateIncome€1,874.99Spending€149.42Net+€1,725.57',
      )
      // The table is there for screen readers while the chart shows.
      const table = within(trend).getByRole('table', {
        name: 'Income and spending in the last 6 months',
      })
      expect(
        within(table)
          .getAllByRole('row')
          .map((row) => row.textContent),
      ).toEqual([
        'MonthIncomeSpendingNet',
        'May€0.00€0.00€0.00',
        'June€0.00€0.00€0.00',
        'July€0.00€0.00€0.00',
        'August€0.00€0.00€0.00',
        'September€1,850.00€750.00+€1,100.00',
        'October (to date)€1,874.99€149.42+€1,725.57',
      ])

      const view = within(trend).getByRole('group', { name: 'View' })
      const chart = within(view).getByRole('button', { name: 'Chart' })
      expect(chart).toHaveAttribute('aria-pressed', 'true')
      fireEvent.click(within(view).getByRole('button', { name: 'Table' }))
      expect(
        within(view).getByRole('button', { name: 'Table' }),
      ).toHaveAttribute('aria-pressed', 'true')
      // The table in sight, the chart and its legend gone.
      expect(within(trend).queryByText('October 2026 · to date')).toBeNull()
      expect(within(trend).getByRole('table')).toBeInTheDocument()
    })

    it('lists the latest six transactions, each opening its detail', async () => {
      const { named } = render()

      const recent = await screen.findByRole('region', {
        name: 'Recent transactions',
      })
      const links = within(recent).getAllByRole('link', {
        name: (name) => name !== 'View all',
      })
      expect(links.map((link) => link.textContent)).toEqual([
        'BrunchFood · Credit card−€18.40Today',
        'GroceriesFood · Everyday checking−€38.72Yesterday',
        'Cinema ticketsLeisure · Credit card−€15.00Yesterday',
        'Emergency fund top-upTransfer · Everyday checking → Emergency fund€200.00Fri, 23 Oct',
        'Navegante monthly passTransport · Everyday checking−€40.00Fri, 23 Oct',
        'Dinner outEditedFood · Credit card−€27.50Thu, 22 Oct',
      ])
      expect(links[0]).toHaveAttribute(
        'href',
        `/transactions/${named('Brunch').id}`,
      )
      expect(
        within(recent).getByRole('link', { name: 'View all' }),
      ).toHaveAttribute('href', '/transactions')
    })

    it('shows the balance of each account and the net worth', async () => {
      render()

      const accounts = await screen.findByRole('region', { name: 'Accounts' })
      expect(items(accounts)).toEqual([
        'Everyday checkingCheckingBalance: €2,184.37',
        'Emergency fundSavingsBalance: €6,500.00',
        'WalletCashBalance: €45.20',
        'Credit cardCredit card · what you oweBalance: −€312.40',
      ])
      expect(accounts).toHaveTextContent('Net worth€8,417.17')
      expect(
        within(accounts).getByRole('link', { name: 'Manage' }),
      ).toHaveAttribute('href', '/accounts')
    })

    it('goes back a month, with the whole month and the trend that ends with it', async () => {
      const { get } = render()
      await screen.findByRole('region', { name: 'Where the income went' })

      fireEvent.click(screen.getByRole('button', { name: 'Previous month' }))

      expect(
        await screen.findByText('Where your money went in September 2026.'),
      ).toBeVisible()
      await waitFor(() =>
        expect(items(region('Where the income went'))).toEqual([
          'Spent€750.0041%',
          'Saved€1,100.0059%',
        ]),
      )
      expect(allocationQueries(get)).toContainEqual({
        from: '2026-09-01',
        to: '2026-09-30',
      })
      expect(region('Spending')).toHaveTextContent(
        '€750.0041% of income · 2 transactions',
      )
      expect(region('Income')).toHaveTextContent('1–30 September')
      expect(items(region('Spending by category'))).toEqual([
        'Housing€750.00, 100% of spending',
      ])
      expect(
        screen.getByText('Where your money went in September 2026.'),
      ).toBeVisible()
      expect(reportQueries(get)).toEqual(
        expect.arrayContaining([
          { from: '2026-09-01', to: '2026-09-30', groupBy: 'category' },
          { from: '2026-04-01', to: '2026-09-30', groupBy: 'month' },
        ]),
      )
      // Its transactions open over the transactions page at that month.
      expect(
        within(region('Recent transactions')).getByRole('link', {
          name: 'View all',
        }),
      ).toHaveAttribute('href', '/transactions?month=2026-09')
    })

    it('says so when a month before had nothing', async () => {
      render('/?month=2026-08')

      const categories = await screen.findByRole('region', {
        name: 'Spending by category',
      })
      expect(categories).toHaveTextContent('Nothing spent in August.')
      expect(region('Recent transactions')).toHaveTextContent(
        'No transactions in August.',
      )
      expect(region('Spending')).toHaveTextContent(
        '€0.00No income to compare with · 0 transactions',
      )
      // Nothing came in to share out, so no shares either.
      expect(items(region('Where the income went'))).toEqual([
        'Spent€0.00',
        'Saved€0.00',
      ])
    })

    it('adds a transaction recorded from the header to the summary', async () => {
      render()
      const spending = await screen.findByRole('region', { name: 'Spending' })
      expect(spending).toHaveTextContent('€149.42')

      fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
      const dialog = await screen.findByRole('dialog', {
        name: 'New transaction',
      })
      fireEvent.change(within(dialog).getByLabelText('Amount'), {
        target: { value: '12,34' },
      })
      fireEvent.change(within(dialog).getByLabelText('Description'), {
        target: { value: 'Bakery' },
      })
      fireEvent.click(within(dialog).getByRole('radio', { name: 'Food' }))
      fireEvent.click(
        within(dialog).getByRole('button', { name: 'Add expense' }),
      )

      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
      await waitFor(() =>
        expect(region('Spending')).toHaveTextContent('€161.76'),
      )
      expect(items(region('Spending by category'))[0]).toBe(
        'Food€106.76, 66% of spending',
      )
      const recent = within(region('Recent transactions')).getAllByRole(
        'link',
        {
          name: (name) => name !== 'View all',
        },
      )
      expect(recent[0]).toHaveTextContent(
        'BakeryFood · Everyday checking−€12.34Today',
      )
    })

    it('is in Portuguese for Portuguese readers', async () => {
      await act(() => i18n.changeLanguage('pt-PT'))
      render()

      const categories = await screen.findByRole('region', {
        name: 'Despesas por categoria',
      })
      // toHaveTextContent turns every kind of space into a plain one.
      expect(categories).toHaveTextContent(
        '1–25 de outubro · 149,42 € no total',
      )
      expect(items(categories)[0]).toBe(
        `Alimentação94,42${NBSP}€, 63% das despesas`,
      )
      expect(items(region('Para onde foram as receitas'))).toEqual([
        `Gasto149,42${NBSP}€8%`,
        `Poupado1725,57${NBSP}€92%dos quais na poupança 200,00${NBSP}€`,
      ])
      expect(
        within(region('Últimos 6 meses')).getByRole('table', {
          name: 'Receitas e despesas nos últimos 6 meses',
        }),
      ).toHaveTextContent('outubro (até hoje)1874,99 €')
      expect(region('Contas')).toHaveTextContent('Património líquido8417,17 €')
    })
  })

  describe('on a phone', () => {
    beforeEach(() => {
      onPhone()
    })

    it('shows what was spent and where the rest went, the top categories and the latest transactions', async () => {
      render()

      const spent = await screen.findByRole('region', {
        name: 'Spent in October',
      })
      expect(spent).toHaveTextContent('€149.428% of €1,874.99 income')
      expect(items(spent)).toEqual([
        'Saved€1,725.5792%of which in savings €200.00',
      ])
      expect(items(region('Top categories'))).toEqual([
        'Food€94.42',
        'Transport€40.00',
        'Leisure€15.00',
      ])
      const recent = region('Recent')
      const links = within(recent).getAllByRole('link', {
        name: (name) => name !== 'See all',
      })
      expect(links.map((link) => link.textContent)).toEqual([
        'BrunchToday · Credit card−€18.40',
        'GroceriesYesterday · Everyday checking−€38.72',
        'Cinema ticketsYesterday · Credit card−€15.00',
      ])
      expect(
        within(recent).getByRole('link', { name: 'See all' }),
      ).toHaveAttribute('href', '/transactions')
      // The month's name alone, as on the phone in the design canvas.
      expect(screen.getByText('October')).toBeInTheDocument()
      // Shorter than on a wide screen: no trend and no accounts.
      expect(screen.queryByRole('region', { name: 'Last 6 months' })).toBeNull()
      expect(screen.queryByRole('region', { name: 'Accounts' })).toBeNull()
    })

    it('shows the four top categories, and all of them on request', async () => {
      const seed = data()
      const more = (description: string, key: string, amountMinor: number) =>
        testTransaction({
          description,
          occurredOn: '2026-10-21',
          categoryId: seed.category(key).id,
          accountId: seed.checking.id,
          amount: euros(amountMinor),
        })
      seed.transactions.push(
        more('Electricity', 'bills', 8815),
        more('Shoes', 'shopping', 6799),
      )
      render('/', seed)

      const top = await screen.findByRole('region', { name: 'Top categories' })
      expect(items(top)).toEqual([
        'Food€94.42',
        'Bills€88.15',
        'Shopping€67.99',
        'Transport€40.00',
      ])
      const seeAll = within(top).getByRole('button', { name: 'See all' })
      expect(seeAll).toHaveAttribute('aria-expanded', 'false')

      fireEvent.click(seeAll)
      expect(items(top)).toHaveLength(5)
      expect(
        within(top).getByRole('button', { name: 'See fewer' }),
      ).toHaveAttribute('aria-expanded', 'true')
    })

    it('says when more went out than came in', async () => {
      const seed = data()
      seed.transactions.push(
        testTransaction({
          description: 'New laptop',
          occurredOn: '2026-10-21',
          categoryId: seed.category('shopping').id,
          accountId: seed.card.id,
          amount: euros(200000),
        }),
      )
      render('/', seed)

      const spent = await screen.findByRole('region', {
        name: 'Spent in October',
      })
      expect(spent).toHaveTextContent(
        '€2,149.42115% of €1,874.99 income€274.43 over income',
      )
      // Saved is negative, in the warning colour; the savings top-up still shows under it.
      expect(items(spent)).toEqual(['Saved−€274.43−15%€200.00 into savings'])
      expect(within(spent).getByText('−€274.43')).toHaveClass('text-taken-text')
      // The bar draws spending only: nothing else is above zero.
      expect(spent.querySelectorAll('[aria-hidden] > div').length).toBe(1)
    })

    describe('before the salary arrives, with savings moved into investments', () => {
      function littleIncome() {
        const seed = data()
        const index = testAccount({ name: 'Index funds', type: 'INVESTMENT' })
        seed.accounts.push(index)
        return {
          ...seed,
          transactions: [
            ...seed.transactions.filter(({ type }) => type === 'EXPENSE'),
            testTransaction({
              type: 'INCOME',
              description: 'Sold a lamp',
              occurredOn: '2026-10-20',
              categoryId: seed.category('salary').id,
              accountId: seed.checking.id,
              amount: euros(4000),
            }),
            testTransaction({
              type: 'TRANSFER',
              description: 'Savings into the fund',
              occurredOn: '2026-10-24',
              fromAccountId: seed.emergency.id,
              toAccountId: index.id,
              amount: euros(300000),
            }),
          ],
        }
      }

      it('gives the amounts without shares far above the income', async () => {
        render('/', littleIncome())

        const spent = await screen.findByRole('region', {
          name: 'Spent in October',
        })
        expect(spent).toHaveTextContent(
          '€149.42€40.00 income€109.42 over income',
        )
        // Saved is what the line above says, not the investment too.
        expect(items(spent)).toEqual([
          'Invested€3,000.00€3,000.00 came from savings',
          'Saved−€109.42',
        ])
        expect(spent).not.toHaveTextContent('%')
        expect(spent.querySelectorAll('[aria-hidden] > div').length).toBe(1)
      })

      it('says the same in Portuguese', async () => {
        await act(() => i18n.changeLanguage('pt-PT'))
        render('/', littleIncome())

        const spent = await screen.findByRole('region', {
          name: 'Gasto em outubro',
        })
        expect(spent).toHaveTextContent('Receitas de 40,00 €')
        expect(items(spent)[0]).toBe(
          `Investido3000,00${NBSP}€3000,00${NBSP}€ vieram da poupança`,
        )
      })
    })
  })

  describe('the budgets', () => {
    it('shows each one against its limit on a wide screen, after the totals', async () => {
      render('/', octoberBudgets())

      const budgets = await screen.findByRole('region', { name: 'Budgets' })
      expect(budgets).toHaveTextContent('€149.42 of €188.00 · 1 over')
      expect(items(budgets)).toEqual([
        'Food€14.42 over, €94.42 of €80.00',
        'Transport€0.00 left, €40.00 of €40.00',
        'Leisure€3.00 left, €15.00 of €18.00',
        'Health€50.00 left, €0.00 of €50.00',
      ])
      expect(within(budgets).getByText('€14.42 over')).toHaveClass(
        'text-over-text',
      )
      expect(
        within(budgets).getByRole('link', { name: 'See all' }),
      ).toHaveAttribute('href', '/budgets')
    })

    it('opens the same month on their page from a past one', async () => {
      render('/?month=2026-09', octoberBudgets())

      expect(
        within(
          await screen.findByRole('region', { name: 'Budgets' }),
        ).getByRole('link', { name: 'See all' }),
      ).toHaveAttribute('href', '/budgets?month=2026-09')
    })

    it('follows an expense that is recorded', async () => {
      render('/', octoberBudgets())
      await screen.findByRole('region', { name: 'Budgets' })

      fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
      const dialog = await screen.findByRole('dialog', {
        name: 'New transaction',
      })
      fireEvent.change(within(dialog).getByLabelText('Amount'), {
        target: { value: '10' },
      })
      fireEvent.change(within(dialog).getByLabelText('Description'), {
        target: { value: 'Museum' },
      })
      fireEvent.click(within(dialog).getByRole('radio', { name: 'Leisure' }))
      fireEvent.click(
        within(dialog).getByRole('button', { name: 'Add expense' }),
      )

      await waitFor(() =>
        // 139% of its limit, now more than food's 118%.
        expect(items(region('Budgets'))[0]).toBe(
          'Leisure€7.00 over, €25.00 of €18.00',
        ),
      )
    })

    it('comes right after what was spent on a phone', async () => {
      onPhone()
      render('/', octoberBudgets())

      await screen.findByRole('region', { name: 'Budgets' })
      expect(
        screen
          .getAllByRole('region')
          .map((card) => within(card).getAllByRole('heading')[0].textContent),
      ).toEqual(['Spent in October', 'Budgets', 'Top categories', 'Recent'])
    })

    it('offers to set the first one on a phone, where no tab leads to them', async () => {
      onPhone()
      render()

      const offer = await screen.findByRole('region', { name: 'Budgets' })
      expect(
        within(offer).getByRole('link', { name: 'Set budgets' }),
      ).toHaveAttribute('href', '/budgets')
      expect(screen.getAllByRole('region').at(-1)).toBe(offer)
    })

    it('says nothing without them on a wide screen, nor for a past month', async () => {
      const { unmount } = render()
      await screen.findByRole('region', { name: 'Spending by category' })
      expect(screen.queryByRole('region', { name: 'Budgets' })).toBeNull()
      unmount()

      onPhone()
      render('/?month=2026-09')
      await screen.findByRole('region', { name: 'Spent in September' })
      expect(screen.queryByRole('region', { name: 'Budgets' })).toBeNull()
    })
  })

  describe('while loading, on errors and before the first transaction', () => {
    it('says it is loading until the reports arrive', async () => {
      const { get } = render()
      const answer = realApi(get)
      let release = () => {}
      const arrived = new Promise<void>((resolve) => (release = resolve))
      get.mockImplementation((async (path: string, init: unknown) => {
        if (path === '/v1/reports/spending') {
          await arrived
        }
        return answer(path, init)
      }) as never)

      expect(await screen.findByRole('status')).toHaveTextContent(
        'Loading your summary…',
      )
      release()
      expect(
        await screen.findByRole('region', { name: 'Spending by category' }),
      ).toBeInTheDocument()
      expect(screen.queryByRole('status')).toBeNull()
    })

    it('says when the summary could not load, and tries again', async () => {
      const seed = data()
      const { get } = mockApi(seed)
      const answer = realApi(get)
      let failing = true
      get.mockImplementation((async (path: string, init: unknown) =>
        failing && path === '/v1/reports/spending'
          ? {
              error: { title: 'Error', status: 503, code: 'unavailable' },
              response: new Response(null, { status: 503 }),
            }
          : answer(path, init)) as never)
      renderApp('/')

      const alert = await screen.findByRole('alert')
      expect(alert).toHaveTextContent('Could not load your summary.')
      failing = false
      fireEvent.click(within(alert).getByRole('button', { name: 'Try again' }))

      expect(
        await screen.findByRole('region', { name: 'Spending by category' }),
      ).toBeInTheDocument()
      expect(screen.queryByRole('alert')).toBeNull()
    })

    it('shows a first step to someone with no accounts and no transactions yet', async () => {
      render('/', { ...data(), accounts: [], transactions: [] })

      const empty = await screen.findByRole('region', {
        name: 'Nothing to sum up yet',
      })
      expect(empty).toHaveTextContent(
        'Start with the accounts your money is in.',
      )
      expect(
        within(empty).getByRole('link', { name: 'Add an account' }),
      ).toHaveAttribute('href', '/accounts')
      expect(
        screen.queryByRole('region', { name: 'Spending by category' }),
      ).toBeNull()
      expect(screen.queryByRole('region', { name: 'Accounts' })).toBeNull()
    })

    it('offers the first transaction to someone with an account, and shows its balance', async () => {
      render('/', {
        ...data(),
        accounts: [
          testAccount({ name: 'Everyday checking', balance: euros(50000) }),
        ],
        transactions: [],
      })

      const empty = await screen.findByRole('region', {
        name: 'Nothing to sum up yet',
      })
      expect(region('Accounts')).toHaveTextContent('Net worth€500.00')
      fireEvent.click(
        within(empty).getByRole('button', { name: 'New transaction' }),
      )
      expect(
        await screen.findByRole('dialog', { name: 'New transaction' }),
      ).toBeInTheDocument()
    })

    it('shows the first step on a phone too, in Portuguese', async () => {
      onPhone()
      await act(() => i18n.changeLanguage('pt-PT'))
      render('/', { ...data(), accounts: [], transactions: [] })

      const empty = await screen.findByRole('region', {
        name: 'Ainda não há nada para resumir',
      })
      expect(
        within(empty).getByRole('link', { name: 'Adicionar conta' }),
      ).toHaveAttribute('href', '/accounts')
    })
  })
})
