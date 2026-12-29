import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ExportQuery } from '@/api/transactions'
import { i18n } from '@/i18n/i18n'
import { mockApi } from '@/test/mockApi'
import { OCTOBER_25, october } from '@/test/october'
import { renderApp } from '@/test/renderApp'

const BYTE_ORDER_MARK = String.fromCharCode(0xfeff)

/** Six rows, invented, as the API would write October in English. */
const OCTOBER_FILE = [
  'Date,Type,Description,Category,Account,Amount,Currency',
  '2026-10-25,Expense,Brunch,Food,Credit card,-18.40,EUR',
  '2026-10-24,Expense,Groceries,Food,Everyday checking,-38.72,EUR',
  '2026-10-23,Transfer,Emergency fund top-up,,Everyday checking,-200.00,EUR',
  '2026-10-23,Transfer,Emergency fund top-up,,Emergency fund,200.00,EUR',
  '2026-10-22,Expense,Dinner out,Food,Credit card,-27.50,EUR',
  '2026-10-21,Expense,Pharmacy,Health,Wallet,-12.90,EUR',
]

/** Only the column names: what the API writes for a period without rows. */
function emptyExport({ language }: ExportQuery) {
  const columns =
    language === 'pt-PT'
      ? 'Data;Tipo;Descrição;Categoria;Conta;Valor;Moeda'
      : 'Date,Type,Description,Category,Account,Amount,Currency'
  return `${BYTE_ORDER_MARK}${columns}\r\n`
}

function octoberFile(query: ExportQuery) {
  return query.from === '2026-10-01'
    ? `${BYTE_ORDER_MARK}${OCTOBER_FILE.join('\r\n')}\r\n`
    : emptyExport(query)
}

/** The query of every `GET /v1/transactions/export` sent so far. */
function exportQueries(get: ReturnType<typeof mockApi>['get']) {
  type Call = [string, { params: { query: ExportQuery } }]
  return (get.mock.calls as unknown as Call[])
    .filter(([path]) => path === '/v1/transactions/export')
    .map(([, init]) => init.params.query)
}

function lastExportQuery(get: ReturnType<typeof mockApi>['get']) {
  return exportQueries(get).at(-1)
}

function preview() {
  return screen.getByRole('region', { name: 'The first rows' })
}

describe('ExportDialog', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
    // jsdom has no object URLs. Left in place after each test: a download revokes its URL a moment
    // later, when the test may be over.
    URL.createObjectURL = vi.fn(() => 'blob:moneytrail/file')
    URL.revokeObjectURL = vi.fn()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  async function open(
    path: (data: ReturnType<typeof october>) => string = () => '/transactions',
  ) {
    const data = october()
    const api = mockApi({ ...data, exportFile: octoberFile })
    renderApp(path(data))
    fireEvent.click(await screen.findByRole('button', { name: 'Export' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'Export transactions',
    })
    return { ...data, ...api, dialog }
  }

  it("shows the first rows of this month's file, of every account, in English", async () => {
    const { get, dialog } = await open()

    expect(
      within(dialog).getByRole('button', { name: 'This month' }),
    ).toHaveAttribute('aria-pressed', 'true')
    expect(dialog).toHaveTextContent('1–31 October 2026')
    expect(within(dialog).getByLabelText('Accounts')).toHaveDisplayValue(
      'All accounts',
    )
    await within(preview()).findByText(OCTOBER_FILE[0])
    expect(
      [...preview().querySelectorAll('div')].map((line) => line.textContent),
    ).toEqual(OCTOBER_FILE.slice(0, 5))
    expect(lastExportQuery(get)).toEqual({
      from: '2026-10-01',
      to: '2026-10-31',
      accountId: undefined,
      language: 'en',
    })
    expect(dialog).toHaveTextContent(
      'A transfer has a row for each account it moves',
    )
    expect(dialog).toHaveTextContent(
      'In English: commas between columns and a decimal point.',
    )
  })

  it('asks for last month, this year or the days chosen', async () => {
    const { get, dialog } = await open()
    await within(preview()).findByText(OCTOBER_FILE[0])

    fireEvent.click(within(dialog).getByRole('button', { name: 'Last month' }))
    expect(dialog).toHaveTextContent('1–30 September 2026')
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({
        from: '2026-09-01',
        to: '2026-09-30',
      }),
    )
    expect(
      await within(dialog).findByText(
        'No transactions in this period: the file only has the column names.',
      ),
    ).toBeInTheDocument()

    fireEvent.click(within(dialog).getByRole('button', { name: 'This year' }))
    expect(dialog).toHaveTextContent('1 January – 31 December 2026')
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({
        from: '2026-01-01',
        to: '2026-12-31',
      }),
    )

    // Last month and this one up to today, which "Last month" does not cover.
    fireEvent.click(within(dialog).getByRole('button', { name: 'Custom' }))
    expect(within(dialog).getByLabelText('From')).toHaveValue('2026-09-01')
    expect(within(dialog).getByLabelText('To')).toHaveValue('2026-10-25')
    expect(dialog).toHaveTextContent('1 September – 25 October 2026')
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({
        from: '2026-09-01',
        to: '2026-10-25',
      }),
    )

    fireEvent.change(within(dialog).getByLabelText('From'), {
      target: { value: '2026-10-01' },
    })
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({
        from: '2026-10-01',
        to: '2026-10-25',
      }),
    )
  })

  it('asks for nothing while the days chosen make no period', async () => {
    const { get, dialog } = await open()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Custom' }))
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({ to: '2026-10-25' }),
    )
    const asked = exportQueries(get).length

    fireEvent.change(within(dialog).getByLabelText('To'), {
      target: { value: '2026-08-31' },
    })
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      'The last day is before the first.',
    )
    expect(within(dialog).getByLabelText('To')).toHaveAttribute(
      'aria-invalid',
      'true',
    )
    expect(
      within(dialog).getByRole('button', { name: 'Download CSV' }),
    ).toBeDisabled()

    fireEvent.change(within(dialog).getByLabelText('From'), {
      target: { value: '' },
    })
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      'Choose the first and the last day.',
    )
    expect(exportQueries(get)).toHaveLength(asked)
  })

  it("starts with the page's account and asks for one account or all", async () => {
    const { card, get, dialog } = await open(
      ({ card }) => `/transactions?account=${card.id}`,
    )

    const accounts = within(dialog).getByLabelText('Accounts')
    expect(accounts).toHaveDisplayValue('Credit card')
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({ accountId: card.id }),
    )
    fireEvent.change(accounts, { target: { value: '' } })
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({ accountId: undefined }),
    )
  })

  it('downloads the file it previews, named after the period, and closes', async () => {
    const saved: { href: string; download: string }[] = []
    const files: Blob[] = []
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      saved.push({ href: this.href, download: this.download })
    })
    vi.mocked(URL.createObjectURL).mockImplementation((file) => {
      files.push(file as Blob)
      return 'blob:moneytrail/export'
    })
    const { get, dialog } = await open()
    await within(preview()).findByText(OCTOBER_FILE[0])
    const asked = exportQueries(get).length

    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Download CSV' }),
    )

    expect(saved).toEqual([
      {
        href: 'blob:moneytrail/export',
        download: 'moneytrail-transactions-2026-10-01-2026-10-31.csv',
      },
    ])
    // The bytes the API sent, the byte order mark included, without asking again.
    // Reading it as text would take the mark off, so its bytes are checked.
    const bytes = new Uint8Array(await files[0].arrayBuffer())
    expect([...bytes.slice(0, 3)]).toEqual([0xef, 0xbb, 0xbf])
    expect(await files[0].text()).toBe(`${OCTOBER_FILE.join('\r\n')}\r\n`)
    expect(exportQueries(get)).toHaveLength(asked)
    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'Export transactions' }),
      ).not.toBeInTheDocument(),
    )
    expect(screen.getByRole('button', { name: 'Export' })).toHaveFocus()
  })

  it('offers to try again when the file could not be prepared', async () => {
    const data = october()
    const { get } = mockApi({ ...data, exportFile: octoberFile })
    // The fake's own answers, but the first export fails.
    const answer = get.getMockImplementation() as unknown as (
      path: string,
      init: unknown,
    ) => Promise<unknown>
    let failures = 1
    get.mockImplementation(((path: string, init: unknown) =>
      path === '/v1/transactions/export' && failures-- > 0
        ? Promise.resolve({
            error: { title: 'Error', status: 503, code: 'service_unavailable' },
            response: new Response(null, { status: 503 }),
          })
        : answer(path, init)) as never)
    renderApp('/transactions')
    fireEvent.click(await screen.findByRole('button', { name: 'Export' }))
    const dialog = await screen.findByRole('dialog')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      'Could not prepare the file.',
    )
    expect(
      within(dialog).getByRole('button', { name: 'Download CSV' }),
    ).toBeDisabled()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Try again' }))

    await within(preview()).findByText(OCTOBER_FILE[0])
    expect(
      within(dialog).getByRole('button', { name: 'Download CSV' }),
    ).toBeEnabled()
  })

  it('is in Portuguese, and asks for the file in Portuguese, when the app is', async () => {
    const data = october()
    const { get } = mockApi({ ...data, exportFile: octoberFile })
    await act(() => i18n.changeLanguage('pt-PT'))
    renderApp('/transactions')

    fireEvent.click(await screen.findByRole('button', { name: 'Exportar' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'Exportar movimentos',
    })

    expect(
      within(dialog).getByRole('button', { name: 'Este mês' }),
    ).toHaveAttribute('aria-pressed', 'true')
    expect(dialog).toHaveTextContent('1–31 de outubro de 2026')
    expect(within(dialog).getByLabelText('Contas')).toHaveDisplayValue(
      'Todas as contas',
    )
    expect(dialog).toHaveTextContent(
      'Em português: ponto e vírgula entre as colunas e vírgula decimal',
    )
    expect(
      within(dialog).getByRole('button', { name: 'Descarregar CSV' }),
    ).toBeInTheDocument()
    await waitFor(() =>
      expect(lastExportQuery(get)).toMatchObject({ language: 'pt-PT' }),
    )
  })

  it('closes with Cancel without downloading anything', async () => {
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click')
    const { dialog } = await open()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(click).not.toHaveBeenCalled()
  })
})
