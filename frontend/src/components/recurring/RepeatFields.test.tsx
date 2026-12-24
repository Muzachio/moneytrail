import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { mockApi } from '@/test/mockApi'
import { OCTOBER_25, october } from '@/test/october'
import { renderApp } from '@/test/renderApp'

const networkError = new TypeError('Failed to fetch')

type Sent = [
  path: string,
  init: { params: { header: Record<string, string> }; body: unknown },
]

/** The calls of `POST` to `path`, typed: the spy cannot see openapi-fetch's overloads. */
function sent(post: ReturnType<typeof mockApi>['post'], path: string) {
  return (post.mock.calls as unknown as Sent[]).filter(
    ([called]) => called === path,
  )
}

function fill(dialog: HTMLElement, label: string | RegExp, value: string) {
  fireEvent.change(within(dialog).getByLabelText(label), {
    target: { value },
  })
}

describe('Repeat, in the transaction dialog', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  async function openNewTransaction() {
    const data = october()
    const api = mockApi(data)
    const rendered = renderApp('/transactions')
    await screen.findByText('9 transactions in October')
    fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'New transaction',
    })
    await within(dialog).findByRole('radio', { name: 'Food' })
    return { ...data, ...api, ...rendered, dialog }
  }

  /** A monthly expense, from 20 September: two of them are due by today. */
  function fillGym(dialog: HTMLElement) {
    fill(dialog, 'Amount', '39,90')
    fill(dialog, 'Description', 'Gym')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Show all' }))
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Health' }))
    fill(dialog, 'Date', '2026-09-20')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Monthly' }))
  }

  it('does not repeat by default', async () => {
    const { dialog } = await openNewTransaction()

    const repeat = within(dialog).getByRole('group', { name: 'Repeat' })
    expect(within(repeat).getByRole('radio', { name: 'Never' })).toBeChecked()
    expect(within(dialog).queryByRole('status')).toBeNull()
    expect(
      within(dialog).getByRole('button', { name: 'Add expense' }),
    ).toBeVisible()
  })

  it('says beforehand what saving records, and when the next one is', async () => {
    const { dialog } = await openNewTransaction()

    fill(dialog, 'Date', '2026-09-20')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Monthly' }))
    expect(dialog).toHaveTextContent('Every month on the 20th.')
    expect(within(dialog).getByRole('status')).toHaveTextContent(
      'Saving records 2 transactions now, from 20 September 2026 to 20 October 2026. The next one is on Friday 20 November 2026.',
    )

    fill(dialog, 'Date', '2026-10-25')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Weekly' }))
    expect(dialog).toHaveTextContent('Every Sunday.')
    expect(within(dialog).getByRole('status')).toHaveTextContent(
      'Saving records this one now. The next one is on Sunday 1 November 2026.',
    )

    fireEvent.click(within(dialog).getByRole('radio', { name: 'On a date' }))
    fill(dialog, 'Last date', '2026-11-14')
    expect(within(dialog).getByRole('status')).toHaveTextContent(
      'Saving records this one now. The next one is on Sunday 1 November 2026. The last one is on Sunday 8 November 2026.',
    )

    fill(dialog, 'Date', '2026-12-31')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Monthly' }))
    fill(dialog, 'Last date', '')
    expect(dialog).toHaveTextContent(
      'Every month on the 31st, or on its last day when it has fewer.',
    )
    expect(within(dialog).getByRole('status')).toHaveTextContent(
      'Saving records nothing yet. The first one is on Thursday 31 December 2026.',
    )
  })

  it('saves a rule that starts on the transaction’s date, and opens it in the Recurring tab', async () => {
    const { dialog, post, router, transactions, category, checking } =
      await openNewTransaction()

    fillGym(dialog)
    fireEvent.click(within(dialog).getByRole('radio', { name: 'On a date' }))
    fill(dialog, 'Last date', '2027-09-20')
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Add and repeat' }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Recurring' }),
    ).toBeVisible()
    expect(sent(post, '/v1/transactions')).toEqual([])
    expect(sent(post, '/v1/recurring-rules')).toEqual([
      [
        '/v1/recurring-rules',
        {
          params: { header: { 'Idempotency-Key': expect.any(String) } },
          body: {
            type: 'EXPENSE',
            amount: { amountMinor: 3990, currency: 'EUR' },
            description: 'Gym',
            categoryId: category('health').id,
            accountId: checking.id,
            frequency: 'MONTHLY',
            startsOn: '2026-09-20',
            endsOn: '2027-09-20',
          },
        },
      ],
    ])
    const recorded = transactions.filter(
      ({ description }) => description === 'Gym',
    )
    expect(recorded.map(({ occurredOn }) => occurredOn)).toEqual([
      '2026-09-20',
      '2026-10-20',
    ])
    expect(recorded[0].origin).toEqual({
      kind: 'RECURRING_RULE',
      sourceId: expect.any(String),
    })
    expect(router.state.location).toMatchObject({
      pathname: '/transactions/recurring',
      hash: `#rule-${recorded[0].origin!.sourceId}`,
    })
    await waitFor(() =>
      expect(document.activeElement).toHaveTextContent('Next: Fri, 20 Nov'),
    )
  })

  it('keeps its key when the person tries again, so the rule is made once', async () => {
    const { dialog, post, transactions, recurringRules } =
      await openNewTransaction()
    const answer = post.getMockImplementation()!
    // Saved by the API, but the answer never arrives.
    post.mockImplementationOnce((async (...args: Parameters<typeof answer>) => {
      await answer(...args)
      throw networkError
    }) as never)

    fillGym(dialog)
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Add and repeat' }),
    )
    await within(dialog).findByText(
      'Could not reach MoneyTrail. Check your connection and try again.',
    )
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Add and repeat' }),
    )

    expect(
      await screen.findByRole('heading', { level: 1, name: 'Recurring' }),
    ).toBeVisible()
    const [first, retried] = sent(post, '/v1/recurring-rules').map(
      ([, init]) => init.params.header['Idempotency-Key'],
    )
    expect(retried).toBe(first)
    expect(recurringRules).toHaveLength(1)
    expect(
      transactions.filter(({ description }) => description === 'Gym'),
    ).toHaveLength(2)
  })

  it('checks the dates before saving', async () => {
    const { dialog, post } = await openNewTransaction()

    fillGym(dialog)
    fireEvent.click(within(dialog).getByRole('radio', { name: 'On a date' }))
    const submit = within(dialog).getByRole('button', {
      name: 'Add and repeat',
    })
    fireEvent.click(submit)
    expect(await within(dialog).findByText('Pick the last date.')).toBeVisible()

    fill(dialog, 'Last date', '2026-09-19')
    fireEvent.click(submit)
    expect(
      await within(dialog).findByText(
        'The last date is before the first, 20 September 2026.',
      ),
    ).toBeVisible()

    const ends = within(dialog).getByRole('radiogroup', { name: 'Ends' })
    fireEvent.click(within(ends).getByRole('radio', { name: 'Never' }))
    fill(dialog, 'Date', '2025-10-24')
    fireEvent.click(submit)
    expect(
      await within(dialog).findByText(
        'A transaction that repeats starts a year ago at the most: on 25 October 2025 or later.',
      ),
    ).toBeVisible()
    expect(sent(post, '/v1/recurring-rules')).toEqual([])
  })

  it('is not offered when editing a transaction', async () => {
    mockApi(october())
    renderApp('/transactions')
    await screen.findByText('9 transactions in October')
    fireEvent.click(screen.getByRole('link', { name: /^Groceries/ }))
    const sheet = await screen.findByRole('dialog', { name: 'Groceries' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'Edit transaction',
    })
    expect(within(dialog).queryByRole('group', { name: 'Repeat' })).toBeNull()
  })

  it('speaks European Portuguese', async () => {
    await act(() => i18n.changeLanguage('pt-PT'))
    mockApi(october())
    renderApp('/transactions')
    fireEvent.click(
      await screen.findByRole('button', { name: 'Novo movimento' }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: 'Novo movimento',
    })

    fill(dialog, 'Data', '2026-09-20')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Mensal' }))
    expect(dialog).toHaveTextContent('Todos os meses, no dia 20.')
    expect(within(dialog).getByRole('status')).toHaveTextContent(
      'Ao guardar, ficam já registados 2 movimentos, de 20 de setembro de 2026 a 20 de outubro de 2026. O próximo: sexta-feira, 20 de novembro de 2026.',
    )
    expect(
      within(dialog).getByRole('button', { name: 'Adicionar e repetir' }),
    ).toBeVisible()
  })
})
