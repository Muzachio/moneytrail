import { useMutation, useQuery } from '@tanstack/react-query'
import { withoutBuyer } from '@/lib/receiptQr'
import { api } from './client'
import { useMoneyMutation } from './moneyMutation'
import { dataOrThrow } from './problem'
import type { components } from './schema'
import { useRefetchAfterMoneyMoved } from './transactions'

export type ReceiptDraft = components['schemas']['ReceiptDraft']
export type ReceiptRecording = components['schemas']['ReceiptRecording']
export type ReceiptDocumentType = components['schemas']['ReceiptDocumentType']
export type NewReceipt = components['schemas']['NewReceipt']
export type Receipt = components['schemas']['Receipt']

/**
 * A receipt's code that the API read, and the draft it made of it. `qrCode` is the text as it was
 * sent, without the buyer's tax ID and country, ready to be sent again to save it.
 */
export type ScannedReceipt = { qrCode: string; draft: ReceiptDraft }

/** A receipt never changes once recorded: it is kept as its QR code gave it. */
export function receiptKey(id: string) {
  return ['receipts', id] as const
}

/**
 * Reads a receipt's code into a draft (`POST /v1/invoices/parse`), which writes nothing. The buyer's
 * tax ID and country (fields B and C) are removed here, before the request, whichever way the code
 * was read (ADR-0019).
 */
export async function parseReceipt(text: string): Promise<ScannedReceipt> {
  const qrCode = withoutBuyer(text)
  const draft = dataOrThrow(
    await api.POST('/v1/invoices/parse', { body: { qrCode } }),
  )
  return { qrCode, draft }
}

export function useParseReceipt() {
  return useMutation({ mutationFn: parseReceipt })
}

/**
 * After a save refused with `receipt_already_recorded` (recorded since it was read, on another
 * device say): the draft read again, which says by which transaction, as if it had been recorded
 * before the scan. `undefined` when it cannot say, and the refusal is all there is to tell.
 */
export async function draftRecordedSince(
  qrCode: string,
): Promise<ScannedReceipt | undefined> {
  try {
    const again = await parseReceipt(qrCode)
    return again.draft.recorded === undefined ? undefined : again
  } catch {
    return undefined
  }
}

/**
 * Records a receipt as an expense (an invoice) or an income (a credit note) and remembers its
 * merchant (`POST /v1/invoices`), with `idempotencyKey` on every attempt: the dialog keeps one key
 * while it is open. Answers the stored receipt, with the id of the transaction recorded from it.
 */
export function useCreateReceipt(idempotencyKey: string) {
  const refetch = useRefetchAfterMoneyMoved()
  return useMoneyMutation({
    idempotencyKey,
    mutationFn: async (receipt: NewReceipt, key: string) =>
      dataOrThrow(
        await api.POST('/v1/invoices', {
          params: { header: { 'Idempotency-Key': key } },
          // Removed again, so that no way of building the request can send them.
          body: { ...receipt, qrCode: withoutBuyer(receipt.qrCode) },
        }),
      ),
    onSuccess: refetch,
  })
}

/** A recorded receipt, for the detail of the transaction recorded from it (its `origin.sourceId`). */
export function useReceipt(id: string) {
  return useQuery({
    queryKey: receiptKey(id),
    queryFn: async () =>
      dataOrThrow(
        await api.GET('/v1/invoices/{id}', { params: { path: { id } } }),
      ),
    staleTime: Infinity,
  })
}
