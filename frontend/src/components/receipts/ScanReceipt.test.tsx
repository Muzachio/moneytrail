import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/i18n/i18n'
import { CameraError } from '@/lib/camera'
import type { TestMerchant } from '@/demo/api/fakeReceipts'
import { mockApi } from '@/test/mockApi'
import { OCTOBER_25, october } from '@/test/october'
import {
  BUYER_TAX_ID,
  fakeStream,
  receiptCode,
  recordedReceipt,
  sentCode,
  SHOP_TAX_ID,
} from '@/test/receipts'
import { renderApp } from '@/test/renderApp'

// jsdom has neither a camera nor a QR reader: both are stood in for, per test.
const camera = vi.hoisted(() => ({ open: vi.fn() }))
vi.mock('@/lib/camera', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/camera')>()),
  openCamera: camera.open,
}))
const reader = vi.hoisted(() => ({ read: vi.fn() }))
vi.mock('@/lib/qrReader', () => ({ qrReader: async () => reader.read }))

type Sent = [
  path: string,
  init: { params?: { header?: Record<string, string> }; body: unknown },
]

/** The calls of `path`, typed: the spy cannot see openapi-fetch's overloads. */
function sent(post: ReturnType<typeof mockApi>['post'], path: string) {
  return (post.mock.calls as unknown as Sent[]).filter(
    ([called]) => called === path,
  )
}

/** Everything sent to the API's receipts, as text: the buyer's tax ID must never be in it. */
function everythingSent(post: ReturnType<typeof mockApi>['post']) {
  return JSON.stringify(
    (post.mock.calls as unknown as Sent[]).filter(([path]) =>
      path.startsWith('/v1/invoices'),
    ),
  )
}

function fill(dialog: HTMLElement, label: string | RegExp, value: string) {
  fireEvent.change(within(dialog).getByLabelText(label), {
    target: { value },
  })
}

describe('Scanning a receipt in the new-transaction dialog', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue()
    camera.open.mockReset()
    camera.open.mockImplementation(async () => fakeStream().stream)
    reader.read.mockReset()
    reader.read.mockResolvedValue(null)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  /** The design canvas' October, with "Mercearia Ribeiro" remembered unless `remembered` is false. */
  function octoberWithShop({ remembered = true } = {}) {
    const data = october()
    const merchants: Record<string, TestMerchant> = remembered
      ? {
          [SHOP_TAX_ID]: {
            name: 'Mercearia Ribeiro',
            categoryId: data.category('food').id,
          },
        }
      : {}
    return { ...data, merchants }
  }

  /** Opens the new-transaction dialog on the transactions page, then its "Scan a receipt". */
  async function openScanner(
    data: Parameters<typeof mockApi>[0] = octoberWithShop(),
  ) {
    const api = mockApi(data)
    const { router } = renderApp('/transactions')
    await screen.findByText(/transactions in October/)
    fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'New transaction',
    })
    await within(dialog).findByRole('radio', { name: 'Food' })
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Scan receipt' }),
    )
    await screen.findByRole('dialog', { name: 'Scan a receipt' })
    return { ...api, dialog, router }
  }

  function pasteCode(dialog: HTMLElement, code: string) {
    fireEvent.click(
      within(dialog).getByRole('radio', { name: 'Paste or photo' }),
    )
    fill(dialog, "Paste the code's text", code)
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Read the code' }),
    )
  }

  it('reads the code with the camera, without the buyer tax ID, and records the expense', async () => {
    const { stream, track } = fakeStream()
    camera.open.mockResolvedValue(stream)
    reader.read.mockResolvedValue(receiptCode())
    const data = octoberWithShop()
    const { dialog, post, receipts } = await openScanner(data)

    // The draft, with what the person told the app about the shop before.
    await within(dialog).findByRole('heading', { name: 'New expense' })
    expect(sent(post, '/v1/invoices/parse')).toEqual([
      ['/v1/invoices/parse', { body: { qrCode: sentCode() } }],
    ])
    // The camera is off once the code is read.
    expect(track.stop).toHaveBeenCalled()
    const card = within(dialog).getByRole('region', { name: 'Receipt' })
    expect(card).toHaveTextContent('Mercearia Ribeiro')
    expect(card).toHaveTextContent('Simplified invoice FS 1A2026/4821')
    expect(card).toHaveTextContent('Total €38.72 · VAT €3.12')
    expect(within(dialog).getByLabelText('Amount')).toHaveValue('38.72')
    expect(within(dialog).getByLabelText('Amount')).toHaveAccessibleDescription(
      'EUR From the receipt',
    )
    expect(within(dialog).getByLabelText('Description')).toHaveValue(
      'Mercearia Ribeiro',
    )
    expect(
      within(dialog).getByLabelText('Description'),
    ).toHaveAccessibleDescription(
      'Name remembered for this shop, tax ID 509 421 733.',
    )
    expect(within(dialog).getByRole('radio', { name: 'Food' })).toBeChecked()
    expect(within(dialog).getByText('Remembered')).toBeVisible()
    expect(within(dialog).getByLabelText('Date')).toHaveValue('2026-10-24')
    // The account is the person's to choose; the first one is offered.
    expect(within(dialog).getByLabelText('Paid from')).toHaveDisplayValue(
      'Everyday checking · €2,184.37',
    )
    expect(
      within(dialog).queryByRole('radio', { name: 'Transfer' }),
    ).not.toBeInTheDocument()

    fill(dialog, 'Paid from', data.wallet.id)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'New expense' })).toBeNull(),
    )
    expect(sent(post, '/v1/invoices')).toEqual([
      [
        '/v1/invoices',
        {
          params: { header: { 'Idempotency-Key': expect.any(String) } },
          body: {
            qrCode: sentCode(),
            accountId: data.wallet.id,
            categoryId: data.category('food').id,
            description: 'Mercearia Ribeiro',
          },
        },
      ],
    ])
    expect(everythingSent(post)).not.toContain(BUYER_TAX_ID)
    expect(everythingSent(post)).not.toContain('C:PT')

    // The transaction recorded opens, with the receipt it came from.
    const detail = await screen.findByRole('dialog', {
      name: 'Mercearia Ribeiro',
    })
    const origin = await within(detail).findByRole('region', {
      name: 'From a receipt',
    })
    expect(origin).toHaveTextContent('Shop tax ID509 421 733')
    expect(origin).toHaveTextContent(
      'DocumentSimplified invoice FS 1A2026/4821',
    )
    expect(origin).toHaveTextContent('ATCUDJJ37MBKV-4821')
    expect(origin).toHaveTextContent('VAT€3.12')
    expect(origin).toHaveTextContent('Receipt total€38.72')
    expect(origin).toHaveTextContent(
      'Your own tax ID is never kept, even when the receipt has it.',
    )
    expect(receipts).toHaveLength(1)

    // …and, closed, the list marks it.
    fireEvent.keyDown(detail, { key: 'Escape' })
    const row = await screen.findByRole('link', { name: /Mercearia Ribeiro/ })
    expect(
      within(row).getByRole('img', { name: 'From a receipt' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: /Groceries/ }),
    ).not.toContainElement(
      screen.queryByRole('img', { name: 'From a receipt' }),
    )
  })

  it('describes a shop never named by its tax ID, and sends only what the person changed', async () => {
    const data = octoberWithShop({ remembered: false })
    const { dialog, post, merchants } = await openScanner(data)

    pasteCode(dialog, receiptCode())

    await within(dialog).findByRole('heading', { name: 'New expense' })
    expect(
      within(dialog).getByRole('region', { name: 'Receipt' }),
    ).toHaveTextContent('Shop with tax ID 509 421 733')
    expect(within(dialog).getByLabelText('Description')).toHaveValue(
      SHOP_TAX_ID,
    )
    expect(
      within(dialog).getByLabelText('Description'),
    ).toHaveAccessibleDescription(
      'Name this shop once. Next time, MoneyTrail fills in the name and the category.',
    )
    expect(within(dialog).getByText('Remembered with the name')).toBeVisible()
    expect(
      within(dialog).getByRole('radio', { name: 'Food' }),
    ).not.toBeChecked()

    fill(dialog, 'Description', 'Mercearia Ribeiro')
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Food' }))
    // Part paid in cash, and the card's day after.
    fill(dialog, 'Amount', '30,00')
    fill(dialog, 'Date', '2026-10-25')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await screen.findByRole('dialog', { name: 'Mercearia Ribeiro' })
    expect(sent(post, '/v1/invoices')[0][1].body).toEqual({
      qrCode: sentCode(),
      accountId: data.checking.id,
      categoryId: data.category('food').id,
      description: 'Mercearia Ribeiro',
      amount: { amountMinor: 3000, currency: 'EUR' },
      occurredOn: '2026-10-25',
    })
    expect(merchants.get(SHOP_TAX_ID)).toEqual({
      name: 'Mercearia Ribeiro',
      categoryId: data.category('food').id,
    })
  })

  it('says a receipt is already recorded before saving, with a link to its transaction', async () => {
    const data = octoberWithShop()
    const { receipt, transaction } = recordedReceipt({
      categoryId: data.category('food').id,
      accountId: data.checking.id,
    })
    const { dialog, post, router } = await openScanner({
      ...data,
      transactions: [...data.transactions, transaction],
      receipts: [receipt],
    })

    pasteCode(dialog, receiptCode())

    const title = await within(dialog).findByText(
      'This receipt is already recorded',
    )
    const notice = title.closest<HTMLElement>('[role="status"]')!
    await waitFor(() =>
      expect(notice).toHaveTextContent(
        'It is in your transactions on Saturday, 24 October: Mercearia Ribeiro, −€38.72. To record it again, reverse that transaction first.',
      ),
    )
    expect(
      within(dialog).getByRole('button', { name: 'Add expense' }),
    ).toBeDisabled()
    expect(sent(post, '/v1/invoices')).toEqual([])

    fireEvent.click(
      within(dialog).getByRole('link', { name: 'Open that transaction' }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/transactions/${transaction.id}`,
      ),
    )
    expect(screen.queryByRole('dialog', { name: 'New expense' })).toBeNull()
  })

  it('says so when the receipt was recorded elsewhere since it was read', async () => {
    const data = octoberWithShop()
    const { dialog, recordReceipt, post } = await openScanner(data)

    pasteCode(dialog, receiptCode())
    await within(dialog).findByRole('heading', { name: 'New expense' })
    // Another device of the person's saves the same receipt meanwhile.
    recordReceipt({
      qrCode: sentCode(),
      accountId: data.checking.id,
      categoryId: data.category('food').id,
      description: 'Mercearia Ribeiro',
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    expect(
      await within(dialog).findByText('This receipt is already recorded'),
    ).toBeVisible()
    expect(
      within(dialog).getByRole('button', { name: 'Add expense' }),
    ).toBeDisabled()
    expect(sent(post, '/v1/invoices')).toHaveLength(1)
  })

  it('keeps one Idempotency-Key while the dialog is open, so a retry records it once', async () => {
    const data = octoberWithShop()
    const { dialog, post, transactions } = await openScanner(data)
    pasteCode(dialog, receiptCode())
    await within(dialog).findByRole('heading', { name: 'New expense' })

    post.mockImplementationOnce(async () => {
      throw new TypeError('Failed to fetch')
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))
    expect(
      await within(dialog).findByText(
        'Could not reach MoneyTrail. Check your connection and try again.',
      ),
    ).toBeVisible()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add expense' }))

    await screen.findByRole('dialog', { name: 'Mercearia Ribeiro' })
    const keys = sent(post, '/v1/invoices').map(
      ([, init]) => init.params?.header?.['Idempotency-Key'],
    )
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
    expect(
      transactions.filter((found) => found.origin?.kind === 'RECEIPT'),
    ).toHaveLength(1)
  })

  it('records a credit note as an income in Refunds', async () => {
    const data = octoberWithShop()
    const { dialog, post } = await openScanner(data)

    pasteCode(dialog, receiptCode({ documentType: 'NC', total: '12.30' }))

    await within(dialog).findByRole('heading', { name: 'New income' })
    expect(
      within(dialog).getByRole('region', { name: 'Receipt' }),
    ).toHaveTextContent('Credit note NC 1A2026/4821')
    expect(within(dialog).getByRole('radio', { name: 'Refunds' })).toBeChecked()
    expect(within(dialog).getByLabelText('Received in')).toBeInTheDocument()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add income' }))

    await screen.findByRole('dialog', { name: 'Mercearia Ribeiro' })
    expect(sent(post, '/v1/invoices')[0][1].body).toMatchObject({
      categoryId: data.category('refunds').id,
    })
  })

  it('tells a code that is not a receipt, and sends nothing', async () => {
    camera.open.mockResolvedValue(fakeStream().stream)
    reader.read.mockResolvedValue('https://example.com/menu')
    const { dialog, post } = await openScanner()

    const alert = await within(dialog).findByRole('alert')
    expect(alert).toHaveTextContent(
      'That code is not from a Portuguese receipt',
    )
    expect(alert).toHaveTextContent(
      'Point the camera at the QR code at the bottom of the receipt, next to the ATCUD.',
    )
    expect(sent(post, '/v1/invoices/parse')).toEqual([])
  })

  it('tells a document the app does not record, as the API refuses it', async () => {
    const { dialog } = await openScanner()

    pasteCode(dialog, receiptCode({ status: 'A' }))
    expect(
      await within(dialog).findByText(
        'This document was cancelled or is not a normal one, so there is nothing to record.',
      ),
    ).toBeVisible()

    pasteCode(dialog, receiptCode({ documentType: 'RC' }))
    expect(
      await within(dialog).findByText(
        'MoneyTrail records invoices, simplified invoices, invoice-receipts and credit notes. This document is none of them.',
      ),
    ).toBeVisible()

    fill(dialog, "Paste the code's text", '  ')
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Read the code' }),
    )
    expect(
      await within(dialog).findByText("Paste the code's text first."),
    ).toBeVisible()
  })

  it.each([
    ['denied', "MoneyTrail can't use the camera"],
    ['missing', 'There is no camera to use'],
    ['failed', 'The camera did not start'],
  ] as const)(
    'says why the camera cannot be used (%s), and offers the code or a photo',
    async (problem, title) => {
      camera.open.mockRejectedValue(new CameraError(problem))
      const { dialog } = await openScanner()

      const alert = await within(dialog).findByRole('alert')
      expect(alert).toHaveTextContent(title)

      fireEvent.click(
        within(alert).getByRole('button', {
          name: 'Paste the code or pick a photo',
        }),
      )
      expect(
        within(dialog).getByLabelText("Paste the code's text"),
      ).toBeVisible()
      expect(
        within(dialog).getByLabelText('Pick a photo of the QR code'),
      ).toBeInTheDocument()
    },
  )

  it('tries the camera again when asked', async () => {
    camera.open.mockRejectedValueOnce(new CameraError('failed'))
    camera.open.mockResolvedValueOnce(fakeStream().stream)
    const { dialog } = await openScanner()

    const alert = await within(dialog).findByRole('alert')
    fireEvent.click(
      within(alert).getByRole('button', { name: 'Try the camera again' }),
    )

    expect(
      await within(dialog).findByText('Looking for the QR code…'),
    ).toBeVisible()
    expect(camera.open).toHaveBeenCalledTimes(2)
  })

  it('reads the code in a picked photo on the device, and says when there is none', async () => {
    const bitmap = { width: 1200, height: 1600, close: vi.fn() }
    vi.stubGlobal(
      'createImageBitmap',
      vi.fn(async () => bitmap),
    )
    const { dialog, post } = await openScanner()
    fireEvent.click(
      within(dialog).getByRole('radio', { name: 'Paste or photo' }),
    )
    const photo = new File(['not a real image'], 'receipt.jpg', {
      type: 'image/jpeg',
    })

    reader.read.mockResolvedValue(null)
    fireEvent.change(
      within(dialog).getByLabelText('Pick a photo of the QR code'),
      {
        target: { files: [photo] },
      },
    )
    expect(
      await within(dialog).findByText(
        'No QR code was found in that photo. Pick one where the whole code is sharp.',
      ),
    ).toBeVisible()

    reader.read.mockResolvedValue(receiptCode())
    fireEvent.change(
      within(dialog).getByLabelText('Pick a photo of the QR code'),
      {
        target: { files: [photo] },
      },
    )
    await within(dialog).findByRole('heading', { name: 'New expense' })
    // The photo itself was read here, and let go: only the code's text was sent.
    expect(reader.read).toHaveBeenLastCalledWith(bitmap)
    expect(bitmap.close).toHaveBeenCalledTimes(2)
    expect(sent(post, '/v1/invoices/parse').at(-1)?.[1].body).toEqual({
      qrCode: sentCode(),
    })
  })

  it('says when the picked file is not a photo', async () => {
    vi.stubGlobal(
      'createImageBitmap',
      vi.fn(async () => {
        throw new DOMException('Not an image', 'InvalidStateError')
      }),
    )
    const { dialog } = await openScanner()
    fireEvent.click(
      within(dialog).getByRole('radio', { name: 'Paste or photo' }),
    )

    fireEvent.change(
      within(dialog).getByLabelText('Pick a photo of the QR code'),
      {
        target: {
          files: [
            new File(['%PDF'], 'receipt.pdf', { type: 'application/pdf' }),
          ],
        },
      },
    )

    expect(
      await within(dialog).findByText(
        'That file could not be opened as a photo. Pick another one.',
      ),
    ).toBeVisible()
  })

  it('goes back to the form typed by hand, and scans again from the draft', async () => {
    const { dialog } = await openScanner()

    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Enter it by hand' }),
    )
    expect(
      await screen.findByRole('dialog', { name: 'New transaction' }),
    ).toBeVisible()
    expect(within(dialog).getByRole('radio', { name: 'Expense' })).toBeChecked()

    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Scan receipt' }),
    )
    pasteCode(dialog, receiptCode())
    await within(dialog).findByRole('heading', { name: 'New expense' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Scan again' }))
    expect(
      await screen.findByRole('dialog', { name: 'Scan a receipt' }),
    ).toBeVisible()
  })

  it('is offered for an expense only', async () => {
    mockApi(octoberWithShop())
    renderApp('/transactions')
    await screen.findByText(/transactions in October/)
    fireEvent.click(screen.getByRole('button', { name: 'New transaction' }))
    const dialog = await screen.findByRole('dialog', {
      name: 'New transaction',
    })
    const scan = () =>
      within(dialog).queryByRole('button', { name: 'Scan receipt' })
    const pick = (type: string) =>
      fireEvent.click(within(dialog).getByRole('radio', { name: type }))
    await within(dialog).findByRole('radio', { name: 'Food' })
    expect(scan()).toBeVisible()

    pick('Income')
    expect(scan()).not.toBeInTheDocument()
    pick('Transfer')
    expect(scan()).not.toBeInTheDocument()
    pick('Expense')
    expect(scan()).toBeVisible()
  })

  it('reads in Portuguese', async () => {
    await i18n.changeLanguage('pt-PT')
    mockApi(octoberWithShop())
    renderApp('/transactions')
    fireEvent.click(
      await screen.findByRole('button', { name: 'Novo movimento' }),
    )
    const dialog = await screen.findByRole('dialog', { name: 'Novo movimento' })
    await within(dialog).findByRole('radio', { name: 'Alimentação' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Ler fatura' }))

    expect(
      await within(dialog).findByText(
        'Se a fatura tiver o teu NIF, ele é retirado neste dispositivo antes de qualquer envio.',
      ),
    ).toBeVisible()
    fireEvent.click(
      within(dialog).getByRole('radio', { name: 'Colar ou foto' }),
    )
    fill(dialog, 'Cola o texto do código', receiptCode())
    fireEvent.click(
      within(dialog).getByRole('button', { name: 'Ler o código' }),
    )

    await within(dialog).findByRole('heading', { name: 'Nova despesa' })
    expect(
      within(dialog).getByRole('region', { name: 'Fatura' }),
    ).toHaveTextContent('Fatura simplificada FS 1A2026/4821')
    expect(within(dialog).getByLabelText('Valor')).toHaveValue('38,72')
  })
})
