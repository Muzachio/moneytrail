import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { mockApi } from '@/test/mockApi'
import { OCTOBER_25 } from '@/test/october'
import { onPhone } from '@/test/phone'
import { octoberRules } from '@/test/recurringRules'
import { renderApp } from '@/test/renderApp'

const networkError = new TypeError('Failed to fetch')

type Sent = [
  path: string,
  init: {
    params: { header: Record<string, string>; path: { id: string } }
    body: unknown
  },
]

/** The calls of `PATCH /v1/recurring-rules/{id}`, typed: the spy cannot see openapi-fetch's overloads. */
function sentChanges(patch: ReturnType<typeof mockApi>['patch']) {
  return (patch.mock.calls as unknown as Sent[]).filter(
    ([path]) => path === '/v1/recurring-rules/{id}',
  )
}

/** The row of the rule called `name`, among the running or the ended ones. */
function row(name: string) {
  return screen
    .getAllByRole('listitem')
    .find((item) => within(item).queryByText(name, { exact: true }) !== null)!
}

async function chooseFromMenu(name: string, item: string) {
  fireEvent.pointerDown(
    screen.getByRole('button', { name: `Options for ${name}` }),
    { button: 0, ctrlKey: false },
  )
  fireEvent.click(await screen.findByRole('menuitem', { name: item }))
}

describe('RecurringPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  async function open(data = octoberRules()) {
    const api = mockApi(data)
    const rendered = renderApp('/transactions/recurring')
    await screen.findByRole('heading', { name: '5 active · 1 paused' })
    return { ...data, ...api, ...rendered }
  }

  it('is a tab of the Transactions page', async () => {
    const { router } = await open()

    const tabs = screen.getByRole('navigation', { name: 'Transactions' })
    expect(
      within(tabs).getByRole('link', { name: 'Recurring' }),
    ).toHaveAttribute('aria-current', 'page')
    fireEvent.click(
      within(tabs).getByRole('link', { name: 'All transactions' }),
    )
    await screen.findByText('9 transactions in October')
    expect(router.state.location.pathname).toBe('/transactions')
    expect(
      screen.getByRole('link', { name: 'All transactions' }),
    ).toHaveAttribute('aria-current', 'page')

    fireEvent.click(screen.getByRole('link', { name: 'Recurring' }))
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Recurring' }),
    ).toBeVisible()
  })

  it('lists the rules with their schedule, next day and state', async () => {
    await open()

    expect(row('Rent')).toHaveTextContent(
      'RentEvery month on the 1st · Housing · Everyday checking−€650.00Next: Sun, 1 Nov',
    )
    expect(row('Salary')).toHaveTextContent(
      'SalaryEvery month on the 1st · Salary · Everyday checking+€1,850.00Next: Sun, 1 Nov',
    )
    expect(row('Monthly savings')).toHaveTextContent(
      'Every month on the 26th · Everyday checking → Emergency fund€200.00Next: Mon, 26 Oct',
    )
    expect(row('Car insurance')).toHaveTextContent(
      'Every year on 14 March · Transport · Everyday checking−€312.40Next: Sun, 14 Mar',
    )
    expect(row('Gym')).toHaveTextContent(
      'GymPausedEvery month on the 3rd · Health · Old debit card−€39.90Not running' +
        'Paused on 3 October 2026: the account Old debit card was archived, so this one could not be recorded.Choose another account',
    )
    // The ended ones are folded away.
    const ended = screen.getByRole('button', { name: 'Ended (1)' })
    expect(ended).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByText('Phone plan')).toBeNull()
    fireEvent.click(ended)
    expect(ended).toHaveAttribute('aria-expanded', 'true')
    expect(row('Phone plan')).toHaveTextContent(
      'Phone planEvery month on the 8th · Bills · Everyday checking · ended on 30 September 2026−€19.99',
    )
    expect(
      within(row('Phone plan')).queryByRole('button', { name: /Options/ }),
    ).toBeNull()
  })

  it('says what the active rules record in the next 30 days', async () => {
    await open()

    const comingUp = screen.getByRole('complementary', { name: 'Coming up' })
    expect(
      within(comingUp)
        .getAllByRole('listitem')
        .map((item) => item.textContent),
    ).toEqual([
      'Oct26Monthly savingsMonday · transfer€200.00',
      'Nov1RentSunday−€650.00',
      'Nov1SalarySunday+€1,850.00',
      'Nov12StreamingThursday−€13.99',
    ])
  })

  it('pauses a rule and resumes it, each change with its own Idempotency-Key', async () => {
    const { patch, rent } = await open()

    await chooseFromMenu('Rent', 'Pause')

    expect(
      await screen.findByRole('heading', { name: '4 active · 2 paused' }),
    ).toBeVisible()
    expect(row('Rent')).toHaveTextContent(
      'You paused it on 25 October 2026. It records nothing until you resume it.',
    )
    expect(row('Rent')).toHaveTextContent('Not running')
    fireEvent.click(within(row('Rent')).getByRole('button', { name: 'Resume' }))

    expect(
      await screen.findByRole('heading', { name: '5 active · 1 paused' }),
    ).toBeVisible()
    expect(row('Rent')).toHaveTextContent('Next: Sun, 1 Nov')
    const changes = sentChanges(patch)
    expect(changes.map(([, init]) => [init.params.path.id, init.body])).toEqual(
      [
        [rent.id, { paused: true }],
        [rent.id, { paused: false }],
      ],
    )
    const [paused, resumed] = changes.map(
      ([, init]) => init.params.header['Idempotency-Key'],
    )
    expect(paused).toEqual(expect.any(String))
    expect(resumed).not.toBe(paused)
  })

  it('ends a rule today, once the person confirms it', async () => {
    const { patch, rent, recurringRules } = await open()

    await chooseFromMenu('Rent', 'End it')
    const confirm = await screen.findByRole('dialog', { name: 'End “Rent”?' })
    expect(confirm).toHaveTextContent(
      'It records nothing after today. The transactions it recorded stay as they are: edit or reverse them in All transactions.',
    )
    fireEvent.click(within(confirm).getByRole('button', { name: 'Keep it' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(sentChanges(patch)).toEqual([])

    await chooseFromMenu('Rent', 'End it')
    fireEvent.click(
      within(
        await screen.findByRole('dialog', { name: 'End “Rent”?' }),
      ).getByRole('button', { name: 'End it' }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(sentChanges(patch).map(([, init]) => init.body)).toEqual([
      { endsOn: '2026-10-25' },
    ])
    expect(
      await screen.findByRole('heading', { name: '4 active · 1 paused' }),
    ).toBeVisible()
    fireEvent.click(screen.getByRole('button', { name: 'Ended (2)' }))
    expect(row('Rent')).toHaveTextContent('ended on 25 October 2026')
    expect(recurringRules.find(({ id }) => id === rent.id)?.endsOn).toBe(
      '2026-10-25',
    )
  })

  it('keeps the confirmation open and says why when ending fails', async () => {
    const { patch } = await open()
    patch.mockRejectedValueOnce(networkError)

    await chooseFromMenu('Rent', 'End it')
    const confirm = await screen.findByRole('dialog', { name: 'End “Rent”?' })
    fireEvent.click(within(confirm).getByRole('button', { name: 'End it' }))

    expect(await within(confirm).findByRole('alert')).toHaveTextContent(
      'Could not reach MoneyTrail. Check your connection and try again.',
    )
    fireEvent.click(within(confirm).getByRole('button', { name: 'End it' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    const [first, retried] = sentChanges(patch).map(
      ([, init]) => init.params.header['Idempotency-Key'],
    )
    expect(retried).toBe(first)
  })

  it('edits a rule, sending only what changed, and shows it in the list', async () => {
    const { patch, router, streaming, wallet } = await open()

    await chooseFromMenu('Streaming', 'Edit')
    const dialog = await screen.findByRole('dialog', {
      name: 'Edit recurring transaction',
    })
    expect(within(dialog).getByLabelText('Amount')).toHaveValue('13.99')
    expect(within(dialog).queryByRole('radio', { name: 'Income' })).toBeNull()
    expect(within(dialog).queryByLabelText('Date')).toBeNull()
    expect(dialog).toHaveTextContent(
      'RepeatsEvery month on the 12th, since 12 March 2026.',
    )
    fireEvent.change(within(dialog).getByLabelText('Amount'), {
      target: { value: '15.99' },
    })
    fireEvent.change(within(dialog).getByLabelText('Paid from'), {
      target: { value: wallet.id },
    })
    fireEvent.click(within(dialog).getByRole('radio', { name: 'On a date' }))
    fireEvent.change(within(dialog).getByLabelText('Last date'), {
      target: { value: '2027-03-12' },
    })
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Save changes' }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(sentChanges(patch).map(([, init]) => init.body)).toEqual([
      {
        amount: { amountMinor: 1599, currency: 'EUR' },
        accountId: wallet.id,
        endsOn: '2027-03-12',
      },
    ])
    expect(row('Streaming')).toHaveTextContent(
      'Every month on the 12th · Leisure · Wallet−€15.99',
    )
    expect(router.state.location.hash).toBe(`#rule-${streaming.id}`)
  })

  it('refuses a last date before today when editing', async () => {
    const { patch } = await open()

    await chooseFromMenu('Streaming', 'Edit')
    const dialog = await screen.findByRole('dialog', {
      name: 'Edit recurring transaction',
    })
    fireEvent.click(within(dialog).getByRole('radio', { name: 'On a date' }))
    fireEvent.change(within(dialog).getByLabelText('Last date'), {
      target: { value: '2026-10-24' },
    })
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Save changes' }),
    )

    expect(
      await within(dialog).findByText(
        'The last date can be today at the earliest.',
      ),
    ).toBeVisible()
    expect(sentChanges(patch)).toEqual([])
  })

  it('resumes a rule the app paused once the person chooses another account', async () => {
    const { patch, checking, gym, recurringRules } = await open()

    fireEvent.click(
      within(row('Gym')).getByRole('button', {
        name: 'Choose another account',
      }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: 'Edit recurring transaction',
    })
    expect(dialog).toHaveTextContent(
      'Saving resumes it from today: the days it was paused are skipped.',
    )
    expect(within(dialog).getByLabelText('Paid from')).toHaveDisplayValue(
      /Old debit card/,
    )
    fireEvent.change(within(dialog).getByLabelText('Paid from'), {
      target: { value: checking.id },
    })
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Save and resume' }),
    )

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(sentChanges(patch).map(([, init]) => init.body)).toEqual([
      { accountId: checking.id, paused: false },
    ])
    expect(
      await screen.findByRole('heading', { name: '6 active' }),
    ).toBeVisible()
    // October's Gym is skipped: it starts again on 3 November.
    expect(row('Gym')).toHaveTextContent(
      'Every month on the 3rd · Health · Everyday checking−€39.90Next: Tue, 3 Nov',
    )
    expect(
      recurringRules.find(({ id }) => id === gym.id)?.pause,
    ).toBeUndefined()
  })

  it('offers a first rule when there is none', async () => {
    const { accounts, categories } = octoberRules()
    const { post } = mockApi({ accounts, categories })
    const { router } = renderApp('/transactions/recurring')

    expect(
      await screen.findByRole('heading', { name: 'Nothing recurring yet' }),
    ).toBeVisible()
    const empty = screen.getByRole('heading', {
      name: 'Nothing recurring yet',
    }).parentElement!
    fireEvent.click(
      within(empty).getByRole('button', { name: 'New recurring transaction' }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: 'New transaction',
    })
    expect(within(dialog).getByRole('radio', { name: 'Monthly' })).toBeChecked()
    // A receipt is never repeated.
    expect(
      within(dialog).queryByRole('button', { name: 'Scan a receipt' }),
    ).toBeNull()
    await within(dialog).findByRole('radio', { name: 'Housing' })
    fireEvent.change(within(dialog).getByLabelText('Amount'), {
      target: { value: '650' },
    })
    fireEvent.change(within(dialog).getByLabelText('Description'), {
      target: { value: 'Rent' },
    })
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Housing' }))
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Add and repeat' }),
    )

    expect(
      await screen.findByRole('heading', { name: '1 active' }),
    ).toBeVisible()
    expect(row('Rent')).toHaveTextContent('Next: Wed, 25 Nov')
    expect(
      (post.mock.calls as unknown as Sent[]).map(([path]) => path),
    ).toEqual(['/v1/recurring-rules'])
    expect(router.state.location.pathname).toBe('/transactions/recurring')
  })

  it('says when the rules could not be loaded, and tries again', async () => {
    const { get } = mockApi(octoberRules())
    const answer = get.getMockImplementation()!
    get.mockImplementation(((path: string, ...rest: unknown[]) =>
      path === '/v1/recurring-rules'
        ? Promise.reject(networkError)
        : (answer as (...args: unknown[]) => unknown)(path, ...rest)) as never)
    renderApp('/transactions/recurring')

    expect(
      await screen.findByText('Could not load your recurring transactions.'),
    ).toBeVisible()
    get.mockImplementation(answer)
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(
      await screen.findByRole('heading', { name: '5 active · 1 paused' }),
    ).toBeVisible()
  })

  it('shows the rule a link points at, the ended ones opened if it is one of them', async () => {
    const data = octoberRules()
    mockApi(data)
    renderApp(`/transactions/recurring#rule-${data.phone.id}`)

    const phone = await screen.findByText('Phone plan')
    expect(screen.getByRole('button', { name: 'Ended (1)' })).toHaveAttribute(
      'aria-expanded',
      'true',
    )
    await waitFor(() => expect(phone.closest('li')).toHaveFocus())
  })

  it('works on a phone', async () => {
    onPhone()
    const { patch, rent } = await open()

    // No room beside the amount: the next day goes under the schedule.
    expect(row('Rent')).toHaveTextContent(
      'RentEvery month on the 1st · Housing · Everyday checkingNext: Sun, 1 Nov−€650.00',
    )
    await chooseFromMenu('Rent', 'Pause')
    await screen.findByRole('heading', { name: '4 active · 2 paused' })
    expect(sentChanges(patch).map(([, init]) => init.params.path.id)).toEqual([
      rent.id,
    ])
  })

  it('speaks European Portuguese', async () => {
    await act(() => i18n.changeLanguage('pt-PT'))
    mockApi(octoberRules())
    renderApp('/transactions/recurring')

    expect(
      await screen.findByRole('heading', { name: '5 ativos · 1 em pausa' }),
    ).toBeVisible()
    expect(screen.getByRole('link', { name: 'Recorrentes' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(row('Rent')).toHaveTextContent(
      'Todos os meses, no dia 1 · Casa · Everyday checking−650,00 €Próximo: domingo, 1/11',
    )
    expect(row('Gym')).toHaveTextContent(
      'Em pausa desde 3 de outubro de 2026: a conta Old debit card foi arquivada, por isso este não pôde ser registado.',
    )
    expect(screen.getByRole('button', { name: 'Terminados (1)' })).toBeVisible()
  })
})
