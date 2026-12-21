import { vi } from 'vitest'
import type { Receipt } from '@/api/invoices'
import type { Transaction } from '@/api/transactions'
import { euros, testId, testTransaction } from '@/test/mockApi'

// Everything here is invented: tax IDs with a valid check digit, a shop, a document and amounts
// that no real receipt carries. A real receipt's code never goes into a test (CLAUDE.md).

/** The shop of the design canvas' receipt. */
export const SHOP_TAX_ID = '509421733'
/** The buyer's tax ID, which must never reach the API. */
export const BUYER_TAX_ID = '123456789'

/**
 * The fiscal QR code's text of a simplified invoice of €38.72 (€3.12 of VAT) from the day before the
 * canvas' "today", with the buyer's tax ID and country in it, as on a receipt the buyer asked to
 * carry their tax ID.
 */
export function receiptCode({
  documentType = 'FS',
  status = 'N',
  date = '20261024',
  total = '38.72',
}: {
  documentType?: string
  status?: string
  date?: string
  total?: string
} = {}) {
  return [
    `A:${SHOP_TAX_ID}`,
    `B:${BUYER_TAX_ID}`,
    'C:PT',
    `D:${documentType}`,
    `E:${status}`,
    `F:${date}`,
    `G:${documentType} 1A2026/4821`,
    'H:JJ37MBKV-4821',
    'I1:PT',
    'I7:35.60',
    'I8:3.12',
    'N:3.12',
    `O:${total}`,
    'Q:ab1C',
    'R:1234',
  ].join('*')
}

/** The same code as the browser sends it: fields B and C removed, the rest as it was. */
export function sentCode(code = receiptCode()) {
  return code
    .split('*')
    .filter((part) => !part.startsWith('B:') && !part.startsWith('C:'))
    .join('*')
}

/** A receipt recorded already, with the transaction recorded from it, for `mockApi`. */
export function recordedReceipt(
  overrides: Partial<Transaction> &
    Pick<Transaction, 'categoryId' | 'accountId'>,
): { receipt: Receipt; transaction: Transaction } {
  const receiptId = testId()
  const transaction = testTransaction({
    description: 'Mercearia Ribeiro',
    amount: euros(3872),
    occurredOn: '2026-10-24',
    recordedAt: '2026-10-24T13:02:00Z',
    origin: { kind: 'RECEIPT', sourceId: receiptId },
    ...overrides,
  })
  return {
    transaction,
    receipt: {
      id: receiptId,
      transactionId: transaction.id,
      merchantTaxId: SHOP_TAX_ID,
      documentType: 'FS',
      documentId: 'FS 1A2026/4821',
      atcud: 'JJ37MBKV-4821',
      issuedOn: '2026-10-24',
      tax: euros(312),
      total: euros(3872),
      recordedAt: '2026-10-24T13:02:00Z',
    },
  }
}

/**
 * Stands in for the camera and the QR reader, which jsdom does not have: `openCamera` (mocked by
 * the test file) answers `stream`, whose tracks can be checked to be stopped, and the reader sees
 * whatever `reader.read` answers, a code's text or `null` for a frame without one.
 */
export function fakeStream() {
  const track = { stop: vi.fn() }
  const stream = { getTracks: () => [track] } as unknown as MediaStream
  return { stream, track }
}
