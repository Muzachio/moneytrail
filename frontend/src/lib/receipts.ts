import type { TFunction } from 'i18next'
import type { Receipt, ReceiptDocumentType, ReceiptDraft } from '@/api/invoices'
import { type Day, monthOf, today } from '@/lib/dates'

/**
 * Where the app goes once a receipt is saved: the transaction recorded from it, which says where
 * it came from, over the list of its month.
 */
export function savedReceiptLocation(saved: Receipt, occurredOn: Day) {
  const month = monthOf(occurredOn)
  return {
    pathname: `/transactions/${saved.transactionId}`,
    search: month === monthOf(today()) ? '' : `?month=${month}`,
  }
}

/**
 * The name the person gave this shop when they last saved one of its receipts. A shop they never
 * named comes back from the API with its tax ID as the description.
 */
export function rememberedName(draft: ReceiptDraft): string | undefined {
  return draft.description === draft.merchantTaxId
    ? undefined
    : draft.description
}

/** "Simplified invoice FS 1A2026/4821". */
export function documentName(
  type: ReceiptDocumentType,
  id: string,
  t: TFunction,
) {
  return t('receipts.document', {
    type: t(`receipts.documentTypes.${type}`),
    id,
  })
}
