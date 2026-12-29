import type { Category } from '@/api/categories'
import type {
  NewReceipt,
  Receipt,
  ReceiptDocumentType,
  ReceiptDraft,
  ReceiptRecording,
} from '@/api/invoices'
import type { Money } from '@/lib/money'
import { type fakeTransactions, Refused } from './fakeTransactions'

/** What the person told the app about a shop: the name and, from an invoice, the category. */
export type TestMerchant = { name: string; categoryId?: string }

const documentTypes: readonly string[] = ['FT', 'FS', 'FR', 'NC']

/** `38.72` → 3872 cents, from the text, as the API's parser reads it. */
function cents(text: string): Money {
  const [units, decimals = ''] = text.split('.')
  return {
    amountMinor: Number(units) * 100 + Number(decimals.padEnd(2, '0')),
    currency: 'EUR',
  }
}

/**
 * The receipts of the in-memory API (#139), enough for the pages that use them: a reader of the
 * invented codes the tests scan (fields A, D to H, N and O, in any order, the rest ignored),
 * each person's merchant memory, and the duplicate rule: a receipt is recorded while the
 * transaction recorded from it, edited or not, is in effect.
 */
export function fakeReceipts(
  ledger: ReturnType<typeof fakeTransactions>,
  categories: Category[],
  merchantsSeed: Record<string, TestMerchant>,
  receiptsSeed: Receipt[],
  newId: () => string,
) {
  const merchants = new Map(Object.entries(merchantsSeed))
  const receipts = receiptsSeed.map((receipt) => ({ ...receipt }))

  function read(qrCode: string) {
    const fields = new Map<string, string>()
    for (const part of qrCode.trim().split('*')) {
      if (part === '') {
        continue
      }
      const colon = part.indexOf(':')
      if (colon <= 0) {
        throw new Refused(422, 'receipt_qr_unreadable')
      }
      fields.set(part.slice(0, colon), part.slice(colon + 1))
    }
    const field = (letter: string) => {
      const value = fields.get(letter)
      if (value === undefined) {
        throw new Refused(422, 'receipt_qr_field_missing')
      }
      return value
    }
    const documentType = field('D')
    if (!documentTypes.includes(documentType)) {
      throw new Refused(422, 'receipt_qr_document_type_not_supported')
    }
    if (field('E') !== 'N') {
      throw new Refused(422, 'receipt_qr_document_not_normal')
    }
    const date = field('F')
    const total = cents(field('O'))
    if (total.amountMinor === 0) {
      throw new Refused(422, 'receipt_qr_total_not_above_zero')
    }
    return {
      merchantTaxId: field('A'),
      documentType: documentType as ReceiptDocumentType,
      issuedOn: `${date.slice(0, 4)}-${date.slice(4, 6)}-${date.slice(6, 8)}`,
      documentId: field('G'),
      atcud: field('H'),
      tax: cents(field('N')),
      total,
    }
  }

  /** The version in effect of the transaction recorded from `receipt`, if it still is. */
  function inEffect(receipt: Receipt) {
    const { currentId } = ledger.detail(receipt.transactionId)
    return currentId
  }

  function recording(
    code: ReturnType<typeof read>,
  ): ReceiptRecording | undefined {
    for (const receipt of receipts) {
      const transactionId = inEffect(receipt)
      if (
        transactionId !== undefined &&
        receipt.merchantTaxId === code.merchantTaxId &&
        receipt.documentId === code.documentId
      ) {
        return { receiptId: receipt.id, transactionId }
      }
    }
    return undefined
  }

  const active = (id: string | undefined) =>
    categories.find((category) => category.id === id && !category.archived)

  function parse(qrCode: string): ReceiptDraft {
    const code = read(qrCode)
    const type = code.documentType === 'NC' ? 'INCOME' : 'EXPENSE'
    const merchant = merchants.get(code.merchantTaxId)
    const category =
      type === 'INCOME'
        ? categories.find(
            (category) => category.key === 'refunds' && !category.archived,
          )
        : active(merchant?.categoryId)
    const recorded = recording(code)
    return {
      type,
      amount: code.total,
      tax: code.tax,
      occurredOn: code.issuedOn,
      description: merchant?.name ?? code.merchantTaxId,
      ...(category !== undefined && { categoryId: category.id }),
      merchantTaxId: code.merchantTaxId,
      documentType: code.documentType,
      documentId: code.documentId,
      atcud: code.atcud,
      ...(recorded !== undefined && { recorded }),
    }
  }

  function create(body: NewReceipt): Receipt {
    const code = read(body.qrCode)
    if (recording(code) !== undefined) {
      throw new Refused(409, 'receipt_already_recorded')
    }
    const type = code.documentType === 'NC' ? 'INCOME' : 'EXPENSE'
    const id = newId()
    const recorded = ledger.record({
      type,
      amount: body.amount ?? code.total,
      occurredOn: body.occurredOn ?? code.issuedOn,
      description: body.description,
      categoryId: body.categoryId,
      accountId: body.accountId,
    })
    const version = ledger.versions.find((found) => found.id === recorded.id)!
    version.origin = { kind: 'RECEIPT', sourceId: id }
    const receipt: Receipt = {
      id,
      transactionId: recorded.id,
      ...code,
      recordedAt: new Date().toISOString(),
    }
    receipts.push(receipt)
    merchants.set(code.merchantTaxId, {
      name: body.description.trim(),
      // A credit note's category, usually Refunds, says nothing about what the shop sells.
      categoryId:
        type === 'EXPENSE'
          ? body.categoryId
          : merchants.get(code.merchantTaxId)?.categoryId,
    })
    return { ...receipt }
  }

  function get(id: string): Receipt {
    const receipt = receipts.find((found) => found.id === id)
    if (receipt === undefined) {
      throw new Refused(404, 'receipt_not_found')
    }
    return { ...receipt }
  }

  return { receipts, merchants, parse, create, get }
}
