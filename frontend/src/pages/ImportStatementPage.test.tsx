import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '@/api/client'
import type { StatementImport } from '@/api/imports'
import { i18n } from '@/i18n/i18n'
import { euros, mockApi, testAccount, testId } from '@/test/mockApi'
import { october, OCTOBER_25 } from '@/test/october'
import { onPhone } from '@/test/phone'
import { renderApp } from '@/test/renderApp'
import {
  choose,
  mapOctoberColumns,
  OCTOBER_STATEMENT,
  pickStatement,
  statementFile,
} from '@/test/statements'

const networkError = new TypeError('Failed to fetch')

const button = (name: string | RegExp) => screen.getByRole('button', { name })
const included = (description: string) =>
  screen.getByRole('checkbox', { name: `Import ${description}` })

describe('Importing a statement', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  function open(data = october()) {
    const mocked = mockApi(data)
    const app = renderApp(`/accounts/${data.checking.id}/import`)
    return { ...data, ...mocked, ...app }
  }

  async function upload(text = OCTOBER_STATEMENT) {
    await pickStatement(statementFile(text))
    fireEvent.click(button('Continue'))
  }

  /** From the file to the review, saying what the columns hold on the way. */
  async function openReview(data = october()) {
    const opened = open(data)
    await upload()
    await screen.findByRole('heading', { name: 'What each column holds' })
    mapOctoberColumns()
    await screen.findByRole('heading', {
      name: 'How the first rows will be read',
    })
    await waitFor(() => expect(button('Continue')).toBeEnabled())
    fireEvent.click(button('Continue'))
    await screen.findByRole('heading', { name: 'Check the rows' })
    return opened
  }

  it('opens from an account, and shows the first rows as they will be read', async () => {
    const data = october()
    mockApi(data)
    renderApp('/accounts')
    fireEvent.keyDown(
      await screen.findByRole('button', { name: /Everyday checking/ }),
      { key: 'Enter' },
    )
    fireEvent.click(
      await screen.findByRole('menuitem', { name: 'Import statement' }),
    )

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: 'Import a statement',
      }),
    ).toBeVisible()
    expect(await screen.findByLabelText('Into account')).toHaveValue(
      data.checking.id,
    )
    expect(button('Continue')).toBeDisabled()
    await upload()

    // The columns, with the file's rows as they are and then as they will be read.
    expect(
      await screen.findByRole('heading', { name: 'What each column holds' }),
    ).toHaveFocus()
    expect(screen.getByText('statement.csv')).toBeVisible()
    expect(
      screen.getByText('5 rows · columns split by semicolons · UTF-8'),
    ).toBeVisible()
    expect(button('Continue')).toBeDisabled()
    mapOctoberColumns()
    const preview = await screen.findByRole('region', {
      name: 'How the first rows will be read',
    })
    expect(within(preview).getAllByRole('listitem')[0]).toHaveTextContent(
      'Wed 21 Oct 2026TRF DE LOJA DE TESTE+€12.30',
    )
    expect(preview).toHaveTextContent('1 of 5 rows cannot be read this way.')
    expect(screen.getByLabelText('Dates look like')).toHaveValue(
      'DAY_MONTH_YEAR',
    )
  })

  it('leaves out what looks recorded, and records the rest as the person says', async () => {
    const data = october()
    const { transactions, router } = await openReview(data)
    expect(
      screen.getByRole('heading', { name: 'Check the rows' }),
    ).toHaveFocus()
    expect(included('SUPERMERCADO')).not.toBeChecked()
    expect(included('SUPERMERCADO')).toHaveAccessibleDescription(
      'Looks like Groceries, −€38.72 on Sat, 24 Oct, which you added by hand.',
    )
    expect(screen.getByText('1 looks like one you have')).toBeVisible()
    expect(
      screen.getByLabelText('Category or account of CAFE DA ESQUINA'),
    ).toHaveDisplayValue('Other')
    choose('Category or account of CAFE DA ESQUINA', data.category('food').id)
    choose('Type of TRF PARA POUPANCA', 'TRANSFER')
    choose('Category or account of TRF PARA POUPANCA', data.emergency.id)
    fireEvent.click(included('TRF DE LOJA DE TESTE'))
    expect(screen.getByText('2 to import')).toBeVisible()
    const recordedBefore = transactions.length
    fireEvent.click(button('Import 2 transactions'))

    expect(await screen.findByRole('progressbar')).toHaveAccessibleName(
      'Recording the transactions…',
    )
    expect(
      await screen.findByRole('heading', {
        name: '2 transactions imported into Everyday checking',
      }),
    ).toHaveFocus()
    const counts = screen
      .getAllByRole('definition')
      .map(({ textContent }) => textContent)
    expect(counts).toEqual(['2', '0', '2', '1'])
    expect(transactions.slice(recordedBefore)).toMatchObject([
      {
        type: 'EXPENSE',
        description: 'CAFE DA ESQUINA',
        occurredOn: '2026-10-24',
        amount: euros(250),
        categoryId: data.category('food').id,
        accountId: data.checking.id,
      },
      {
        type: 'TRANSFER',
        description: 'TRF PARA POUPANCA',
        amount: euros(7500),
        fromAccountId: data.checking.id,
        toAccountId: data.emergency.id,
      },
    ])

    // Where they are: the month of the latest one, in this account.
    fireEvent.click(screen.getByRole('link', { name: 'See the transactions' }))
    expect(
      await screen.findByRole('link', { name: /^CAFE DA ESQUINA/ }),
    ).toBeVisible()
    expect(router.state.location.search).toBe(
      `?account=${data.checking.id}&month=2026-10`,
    )
  })

  it('is told by each of its transactions, with a link to it', async () => {
    const data = october()
    const imported: StatementImport = {
      id: testId(),
      accountId: data.checking.id,
      status: 'RECORDED',
      createdAt: '2026-10-25T09:00:00Z',
      report: { recorded: 2, importedBefore: 0, leftOut: 0, unreadable: 0 },
    }
    for (const description of ['Groceries', 'Emergency fund top-up']) {
      data.named(description).origin = {
        kind: 'IMPORT',
        sourceId: imported.id,
      }
    }
    mockApi({ ...data, imports: [imported] })
    renderApp('/transactions')
    const groceries = await screen.findByRole('link', { name: /^Groceries/ })
    expect(
      within(groceries).getByRole('img', { name: 'Imported from a statement' }),
    ).toBeVisible()
    expect(
      screen.getAllByRole('img', { name: 'Imported from a statement' }),
    ).toHaveLength(2)
    fireEvent.click(groceries)

    const origin = await screen.findByRole('region', {
      name: 'Imported from a statement',
    })
    await waitFor(() =>
      expect(origin).toHaveTextContent('Statement ofEveryday checking'),
    )
    expect(origin).toHaveTextContent('Together with2 transactions in all')
    fireEvent.click(
      within(origin).getByRole('link', { name: 'See that import' }),
    )
    expect(
      await screen.findByRole('heading', {
        name: '2 transactions imported into Everyday checking',
      }),
    ).toBeVisible()
  })

  it('never sends the name of the file', async () => {
    const { post, checking } = open()
    await pickStatement(statementFile(OCTOBER_STATEMENT, 'Ana Teste.csv'))
    fireEvent.click(button('Continue'))
    await screen.findByText('Ana Teste.csv')

    const [path, init] = post.mock.calls[0] as unknown as [
      string,
      {
        params: unknown
        headers: unknown
        bodySerializer: (body: unknown) => unknown
        body: unknown
      },
    ]
    expect(path).toBe('/v1/imports')
    expect(init.params).toEqual({ query: { accountId: checking.id } })
    expect(init.headers).toEqual({ 'Content-Type': 'text/csv' })
    expect(init.bodySerializer(init.body)).toBe(init.body)
    expect(JSON.stringify(post.mock.calls)).not.toContain('Ana Teste')
  })

  it('goes straight to the review the next time, and skips what is already in', async () => {
    const { checking, router } = await openReview()
    fireEvent.click(button('Import 3 transactions'))
    fireEvent.click(
      await screen.findByRole('link', { name: 'Import another file' }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/accounts/${checking.id}/import`,
      ),
    )
    await upload(
      OCTOBER_STATEMENT.replace(
        'Total;',
        '25-10-2026;25-10-2026;CAFE DA ESQUINA;1,80;;894,28\r\nTotal;',
      ),
    )

    expect(
      await screen.findByRole('heading', { name: 'Check the rows' }),
    ).toBeVisible()
    expect(screen.getByText('3 imported before, skipped')).toBeVisible()
    expect(button('Import 1 transaction')).toBeEnabled()
    // Closed, and with nothing to choose.
    expect(
      screen.queryByRole('checkbox', { name: 'Import TRF PARA POUPANCA' }),
    ).toBeNull()
    fireEvent.click(button('Imported before (3)'))
    expect(screen.getByText('TRF PARA POUPANCA')).toBeVisible()
  })

  it('asks for the account of a transfer before it confirms', async () => {
    const { post } = await openReview()
    choose('Type of TRF PARA POUPANCA', 'TRANSFER')
    fireEvent.click(button('Import 3 transactions'))

    const account = screen.getByLabelText(
      'Category or account of TRF PARA POUPANCA',
    )
    expect(account).toHaveFocus()
    expect(account).toBeInvalid()
    expect(account).toHaveDisplayValue('Pick an account.')
    expect(
      within(account)
        .getAllByRole('option')
        .map(({ textContent }) => textContent),
    ).toEqual([
      'Pick an account.',
      'To Emergency fund',
      'To Wallet',
      'To Credit card',
    ])
    // Only the upload.
    expect(post).toHaveBeenCalledTimes(1)
  })

  it('keeps what was changed when the person looks back at the columns, but not once they change', async () => {
    await openReview()
    fireEvent.click(included('CAFE DA ESQUINA'))
    fireEvent.click(button('Back'))
    await screen.findByRole('heading', { name: 'What each column holds' })
    fireEvent.click(button('Continue'))
    expect(included('CAFE DA ESQUINA')).not.toBeChecked()

    fireEvent.click(button('Back'))
    choose('What the column Data Valor holds', 'date')
    await waitFor(() => expect(button('Continue')).toBeEnabled())
    fireEvent.click(button('Continue'))
    expect(included('CAFE DA ESQUINA')).toBeChecked()
  })

  it('says which row was refused, with the choices as they were', async () => {
    const data = october()
    const { put } = await openReview(data)
    choose('Type of TRF PARA POUPANCA', 'TRANSFER')
    choose('Category or account of TRF PARA POUPANCA', data.emergency.id)
    fireEvent.click(included('TRF DE LOJA DE TESTE'))
    // Archived on another device meanwhile.
    await api.PATCH('/v1/accounts/{id}', {
      params: { path: { id: data.emergency.id } },
      body: { archived: true },
    })
    const mapped = put.mock.calls.length
    fireEvent.click(button('Import 2 transactions'))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Nothing was recorded, because line 5 was refused. Correct it and import again.',
    )
    expect(included('TRF DE LOJA DE TESTE')).not.toBeChecked()
    expect(included('CAFE DA ESQUINA')).toBeChecked()
    expect(screen.getByLabelText('Type of TRF PARA POUPANCA')).toHaveValue(
      'TRANSFER',
    )
    choose('Type of TRF PARA POUPANCA', 'EXPENSE')
    fireEvent.click(button('Import 2 transactions'))
    expect(
      await screen.findByRole('heading', {
        name: '2 transactions imported into Everyday checking',
      }),
    ).toBeVisible()
    expect(put).toHaveBeenCalledTimes(mapped)
  })

  it('says why a file is refused, and takes another', async () => {
    const { post } = open()
    await pickStatement(statementFile(new Uint8Array(1_048_577)))
    expect(screen.getByRole('alert')).toHaveTextContent('larger than 1 MB')
    expect(button('Continue')).toBeDisabled()
    expect(post).not.toHaveBeenCalled()

    await upload('01-10-2026;Tea;-1,00\n02-10-2026;Tea;-1,00')
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'no line with the column names',
    )

    await upload()
    expect(
      await screen.findByRole('heading', { name: 'What each column holds' }),
    ).toBeVisible()
  })

  it('takes a dropped file', async () => {
    open()
    const file = statementFile(OCTOBER_STATEMENT, 'dropped.csv')
    fireEvent.drop(
      await screen.findByText('Drop the CSV file from your bank here'),
      {
        dataTransfer: { files: { item: () => file } },
      },
    )
    expect(screen.getByText('dropped.csv')).toBeVisible()
    expect(button('Continue')).toBeEnabled()
  })

  it('discards the file, or changes it for another', async () => {
    const { router, imports, checking } = open()
    await upload()
    fireEvent.click(
      await screen.findByRole('button', { name: 'Choose another file' }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/accounts/${checking.id}/import`,
      ),
    )
    expect(imports).toHaveLength(0)

    await upload()
    fireEvent.click(
      await screen.findByRole('button', { name: 'Discard the file' }),
    )
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Accounts' }),
    ).toBeVisible()
    expect(imports).toHaveLength(0)
  })

  it('says so when a request fails, and tries again', async () => {
    const { put, remove, checking, imports } = open()
    await upload()
    await screen.findByRole('heading', { name: 'What each column holds' })
    put.mockRejectedValueOnce(networkError)
    mapOctoberColumns()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Could not read the file this way.',
    )
    fireEvent.click(button('Try again'))
    await screen.findByRole('heading', {
      name: 'How the first rows will be read',
    })
    expect(screen.queryByRole('alert')).toBeNull()

    remove.mockRejectedValueOnce(networkError)
    fireEvent.click(button('Discard the file'))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Could not discard the file.',
    )
    expect(imports[0].accountId).toBe(checking.id)
  })

  it('shows a long file fifty rows at a time', async () => {
    const rows = Array.from(
      { length: 60 },
      (_, index) => `20-10-2026;20-10-2026;ROW ${index};1,${10 + index};;0,00`,
    )
    open()
    await upload([OCTOBER_STATEMENT.split('\r\n')[0], ...rows].join('\n'))
    await screen.findByRole('heading', { name: 'What each column holds' })
    mapOctoberColumns()
    await waitFor(() => expect(button('Continue')).toBeEnabled())
    fireEvent.click(button('Continue'))

    expect(await screen.findByText('Showing 50 of 60 rows')).toBeVisible()
    expect(button('Import 60 transactions')).toBeEnabled()
    expect(screen.getAllByRole('checkbox')).toHaveLength(50)
    fireEvent.click(button('Show more'))
    expect(screen.getAllByRole('checkbox')).toHaveLength(60)
  })

  it('waits for an import opened while it is being recorded', async () => {
    const data = october()
    const recording: StatementImport = {
      id: testId(),
      accountId: data.checking.id,
      status: 'RECORDING',
      createdAt: '2026-10-25T11:59:00Z',
    }
    const { imports } = mockApi({ ...data, imports: [recording] })
    renderApp(`/accounts/${data.checking.id}/import/${recording.id}`)
    expect(await screen.findByText(/You can leave this page/)).toBeVisible()

    Object.assign(imports[0], {
      status: 'RECORDED',
      report: { recorded: 1, importedBefore: 4, leftOut: 0, unreadable: 0 },
    })
    expect(
      await screen.findByRole('heading', {
        name: '1 transaction imported into Everyday checking',
      }),
    ).toBeVisible()
    // Opened from elsewhere: it does not know which month they are in.
    expect(
      screen.getByRole('link', { name: 'See the transactions' }),
    ).toHaveAttribute('href', `/transactions?account=${data.checking.id}`)
  })

  it('says when the import is gone, and when it could not be loaded', async () => {
    const data = october()
    const { get } = mockApi(data)
    const path = `/accounts/${data.checking.id}/import/${testId()}`
    const { unmount } = renderApp(path)
    expect(
      await screen.findByRole('heading', {
        name: 'This statement is no longer here',
      }),
    ).toBeVisible()
    expect(
      screen.getByRole('link', { name: 'Import another file' }),
    ).toHaveAttribute('href', `/accounts/${data.checking.id}/import`)
    unmount()

    const answer = get.getMockImplementation()!
    get.mockImplementation(((asked: string, ...rest: unknown[]) =>
      asked === '/v1/imports/{id}'
        ? Promise.reject(networkError)
        : (answer as (...args: unknown[]) => unknown)(asked, ...rest)) as never)
    renderApp(path)
    expect(
      await screen.findByText(/^Could not load the statement\./),
    ).toBeVisible()
    get.mockImplementation(answer)
    fireEvent.click(button('Try again'))
    expect(
      await screen.findByRole('heading', {
        name: 'This statement is no longer here',
      }),
    ).toBeVisible()
  })

  it('needs an account that can take a statement', async () => {
    const data = october()
    const group = testAccount({ name: 'Trip', type: 'GROUP' })
    mockApi({ ...data, accounts: [group] })
    renderApp(`/accounts/${group.id}/import`)

    expect(
      await screen.findByRole('heading', { name: 'Add an account first' }),
    ).toBeVisible()
  })

  it('offers no import on a group account', async () => {
    const data = october()
    const group = testAccount({ name: 'Trip', type: 'GROUP' })
    mockApi({ ...data, accounts: [...data.accounts, group] })
    renderApp('/accounts')
    await screen.findByText('Trip')

    const menu = screen.queryByRole('button', { name: /Trip/ })
    if (menu !== null) {
      fireEvent.keyDown(menu, { key: 'Enter' })
    }
    expect(
      screen.queryByRole('menuitem', { name: 'Import statement' }),
    ).toBeNull()
  })

  it('works on a phone, in European Portuguese', async () => {
    onPhone()
    await act(() => i18n.changeLanguage('pt-PT'))
    const { checking } = open()
    const input = await screen.findByLabelText(/Larga aqui o ficheiro CSV/)
    const file = statementFile(OCTOBER_STATEMENT)
    fireEvent.change(input, { target: { files: { item: () => file } } })
    fireEvent.click(button('Continuar'))
    await screen.findByRole('heading', { name: 'O que tem cada coluna' })
    for (const [column, role] of [
      ['Data Mov.', 'date'],
      ['Descrição', 'description'],
      ['Débito', 'debit'],
      ['Crédito', 'credit'],
    ]) {
      choose(`O que tem a coluna ${column}`, role)
    }
    await waitFor(() => expect(button('Continuar')).toBeEnabled())
    fireEvent.click(button('Continuar'))

    await screen.findByRole('heading', { name: 'Revê as linhas' })
    expect(
      screen.getByRole('checkbox', { name: 'Importar SUPERMERCADO' }),
    ).toHaveAccessibleDescription(/^Parecida com Groceries/)
    fireEvent.click(button('Importar 3 movimentos'))
    expect(
      await screen.findByRole('heading', {
        name: `3 movimentos importados para ${checking.name}`,
      }),
    ).toBeVisible()
  })
})
