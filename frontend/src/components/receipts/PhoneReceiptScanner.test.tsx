import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { CameraError } from '@/lib/camera'
import { mockApi } from '@/test/mockApi'
import { OCTOBER_25, october } from '@/test/october'
import { onPhone } from '@/test/phone'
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

function sent(post: ReturnType<typeof mockApi>['post'], path: string) {
  return (post.mock.calls as unknown as Sent[]).filter(
    ([called]) => called === path,
  )
}

describe('Scanning a receipt on a phone', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    vi.useFakeTimers({ now: OCTOBER_25, toFake: ['Date'] })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue()
    onPhone()
    camera.open.mockReset()
    camera.open.mockImplementation(async () => fakeStream().stream)
    reader.read.mockReset()
    reader.read.mockResolvedValue(null)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  function octoberWithShop() {
    const data = october()
    return {
      ...data,
      merchants: {
        [SHOP_TAX_ID]: {
          name: 'Mercearia Ribeiro',
          categoryId: data.category('food').id,
        },
      },
    }
  }

  /** Opens the scanner from the Summary's header, as in the design canvas. */
  async function openScanner(
    data: Parameters<typeof mockApi>[0] = octoberWithShop(),
  ) {
    const api = mockApi(data)
    const { router } = renderApp('/')
    await screen.findByRole('heading', { name: 'Summary' })
    fireEvent.click(
      await screen.findByRole('button', { name: 'Scan a receipt' }),
    )
    const scanner = await screen.findByRole('dialog', {
      name: 'Scan a receipt',
    })
    return { ...api, scanner, router }
  }

  it('scans from the Summary header and saves a remembered shop receipt in two taps', async () => {
    const { stream, track } = fakeStream()
    camera.open.mockResolvedValue(stream)
    reader.read.mockResolvedValue(receiptCode())
    const data = octoberWithShop()
    const { scanner, post, router } = await openScanner(data)

    const sheet = await within(scanner).findByRole('region', {
      name: 'Receipt read',
    })
    expect(sent(post, '/v1/invoices/parse')[0][1].body).toEqual({
      qrCode: sentCode(),
    })
    expect(sheet).toHaveTextContent('Mercearia Ribeiro')
    expect(sheet).toHaveTextContent('Food · remembered for this shop')
    expect(sheet).toHaveTextContent('−€38.72')
    expect(sheet).toHaveTextContent('DateSat, 24 Oct')
    expect(sheet).toHaveTextContent('VAT€3.12')
    expect(sheet).toHaveTextContent('DocumentFS 1A2026/4821')
    expect(sheet).toHaveTextContent(
      'Your own tax ID was removed before sending',
    )
    expect(within(sheet).getByLabelText('Paid from')).toHaveDisplayValue(
      'Everyday checking',
    )

    fireEvent.change(within(sheet).getByLabelText('Paid from'), {
      target: { value: data.card.id },
    })
    fireEvent.click(within(sheet).getByRole('button', { name: 'Add expense' }))

    await waitFor(() =>
      expect(router.state.location.pathname).toMatch(/^\/transactions\/.+/),
    )
    expect(sent(post, '/v1/invoices')).toEqual([
      [
        '/v1/invoices',
        {
          params: { header: { 'Idempotency-Key': expect.any(String) } },
          body: {
            qrCode: sentCode(),
            accountId: data.card.id,
            categoryId: data.category('food').id,
            description: 'Mercearia Ribeiro',
          },
        },
      ],
    ])
    expect(JSON.stringify(post.mock.calls)).not.toContain(BUYER_TAX_ID)
    expect(track.stop).toHaveBeenCalled()
    expect(
      await screen.findByRole('region', { name: 'From a receipt' }),
    ).toBeInTheDocument()
  })

  it('changes the details in the transaction dialog', async () => {
    reader.read.mockResolvedValue(receiptCode())
    const { scanner } = await openScanner()

    const sheet = await within(scanner).findByRole('region', {
      name: 'Receipt read',
    })
    fireEvent.click(
      within(sheet).getByRole('button', { name: 'Change the details' }),
    )

    const dialog = await screen.findByRole('dialog', { name: 'New expense' })
    expect(within(dialog).getByLabelText('Amount')).toHaveValue('38.72')
    expect(within(dialog).getByLabelText('Description')).toHaveValue(
      'Mercearia Ribeiro',
    )
    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'Scan a receipt' }),
      ).toBeNull(),
    )
  })

  it('takes a shop never named straight to the form, to name it', async () => {
    reader.read.mockResolvedValue(receiptCode())
    await openScanner(october())

    const dialog = await screen.findByRole('dialog', { name: 'New expense' })
    expect(within(dialog).getByLabelText('Description')).toHaveValue(
      SHOP_TAX_ID,
    )
    expect(
      within(dialog).getByText(
        'Name this shop once. Next time, MoneyTrail fills in the name and the category.',
      ),
    ).toBeVisible()
  })

  it('says a receipt is already recorded, opens that transaction or scans another', async () => {
    reader.read.mockResolvedValue(receiptCode())
    const data = octoberWithShop()
    const { receipt, transaction } = recordedReceipt({
      categoryId: data.category('food').id,
      accountId: data.checking.id,
    })
    const { scanner, router, post } = await openScanner({
      ...data,
      transactions: [...data.transactions, transaction],
      receipts: [receipt],
    })

    const sheet = await within(scanner).findByRole('region', {
      name: 'Receipt read',
    })
    expect(sheet).toHaveTextContent('Already recorded')
    await waitFor(() =>
      expect(sheet).toHaveTextContent(
        'It is in your transactions on Saturday, 24 October: Mercearia Ribeiro, −€38.72. To record it again, reverse that transaction first.',
      ),
    )
    expect(
      within(sheet).queryByRole('button', { name: 'Add expense' }),
    ).toBeNull()

    reader.read.mockResolvedValue(null)
    fireEvent.click(
      within(sheet).getByRole('button', { name: 'Scan another receipt' }),
    )
    expect(
      await within(scanner).findByText('Looking for the QR code…'),
    ).toBeVisible()

    reader.read.mockResolvedValue(receiptCode())
    const again = await within(scanner).findByRole('region', {
      name: 'Receipt read',
    })
    fireEvent.click(
      within(again).getByRole('link', { name: 'Open that transaction' }),
    )
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/transactions/${transaction.id}`,
      ),
    )
    expect(sent(post, '/v1/invoices')).toEqual([])
  })

  it('says why the camera cannot be used, and reads the pasted code instead', async () => {
    camera.open.mockRejectedValue(new CameraError('denied'))
    const { scanner } = await openScanner()

    expect(
      await within(scanner).findByText("MoneyTrail can't use the camera"),
    ).toBeVisible()
    expect(
      within(scanner).getByText(
        "Allow the camera for this site in your browser's settings, or use the code's text or a photo instead.",
      ),
    ).toBeVisible()
    expect(
      within(scanner).getByText(
        "The photo is read on this phone. Only the code's text is sent, without your own tax ID.",
      ),
    ).toBeVisible()

    fireEvent.change(within(scanner).getByLabelText("Paste the code's text"), {
      target: { value: receiptCode() },
    })
    fireEvent.click(
      within(scanner).getByRole('button', { name: 'Read the code' }),
    )

    expect(
      await within(scanner).findByRole('region', { name: 'Receipt read' }),
    ).toHaveTextContent('Mercearia Ribeiro')
  })

  it('switches from the camera to the code text and back', async () => {
    const { scanner } = await openScanner()
    await within(scanner).findByText('Looking for the QR code…')

    fireEvent.click(
      within(scanner).getByRole('button', { name: 'Paste the code' }),
    )
    expect(
      within(scanner).getByLabelText("Paste the code's text"),
    ).toBeVisible()

    fireEvent.click(
      within(scanner).getByRole('button', { name: 'Use the camera' }),
    )
    expect(
      await within(scanner).findByText('Looking for the QR code…'),
    ).toBeVisible()
    expect(camera.open).toHaveBeenCalledTimes(2)
  })

  it('covers the picture on an iPhone until Safari paints it at its size, reading codes meanwhile', async () => {
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(
      'Mozilla/5.0 (iPhone; CPU iPhone OS 18_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.6 Mobile/15E148 Safari/604.1',
    )
    const { scanner } = await openScanner()

    await waitFor(() => expect(reader.read).toHaveBeenCalled())
    expect(within(scanner).getByText('Starting the camera…')).toBeVisible()
    expect(scanner.querySelector('video + span')).not.toHaveClass('opacity-0')

    expect(
      await within(scanner).findByText(
        'Looking for the QR code…',
        {},
        { timeout: 3000 },
      ),
    ).toBeVisible()
    expect(scanner.querySelector('video + span')).toHaveClass('opacity-0')
  })

  it('tells a code that is not a receipt over the picture', async () => {
    reader.read.mockResolvedValue('WIFI:S:Cafe;T:WPA;P:secret;;')
    const { scanner, post } = await openScanner()

    const alert = await within(scanner).findByRole('alert')
    expect(alert).toHaveTextContent(
      'That code is not from a Portuguese receiptPoint the camera at the QR code at the bottom of the receipt, next to the ATCUD.',
    )
    expect(sent(post, '/v1/invoices/parse')).toEqual([])
  })

  it('closes and turns the camera off', async () => {
    const { stream, track } = fakeStream()
    camera.open.mockResolvedValue(stream)
    const { scanner } = await openScanner()
    await within(scanner).findByText('Looking for the QR code…')

    fireEvent.click(within(scanner).getByRole('button', { name: 'Close' }))

    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: 'Scan a receipt' }),
      ).toBeNull(),
    )
    expect(track.stop).toHaveBeenCalled()
  })
})
