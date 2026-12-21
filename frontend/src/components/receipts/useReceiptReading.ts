import type { TFunction } from 'i18next'
import { useRef, useState } from 'react'
import { type ScannedReceipt, useParseReceipt } from '@/api/invoices'
import { ApiError } from '@/api/problem'
import { apiErrorMessage } from '@/lib/forms'
import { qrReader } from '@/lib/qrReader'
import { looksLikeReceipt } from '@/lib/receiptQr'

/** Where a code came from: each shows its own problems next to it. */
export type CodeSource = 'camera' | 'text' | 'photo'

/** Why the API, or the app before it, refused a code: it is not a receipt the app records. */
type Refusal = 'notReceipt' | 'notSupported' | 'notNormal' | 'zeroTotal'

/** Why a code did not become a draft. */
export type ReadingProblem = { source: CodeSource } & (
  | { kind: Refusal }
  | { kind: 'noCode' }
  | { kind: 'notImage' }
  | { kind: 'failed'; error: unknown }
)

function refusal(error: unknown): Refusal | undefined {
  if (!(error instanceof ApiError)) {
    return undefined
  }
  switch (error.code) {
    case 'receipt_qr_document_type_not_supported':
      return 'notSupported'
    case 'receipt_qr_document_not_normal':
      return 'notNormal'
    case 'receipt_qr_total_not_above_zero':
      return 'zeroTotal'
    // A text the spec refuses before the parser sees it, such as one too long for a receipt.
    case 'bad_request':
      return 'notReceipt'
  }
  return error.code?.startsWith('receipt_qr_') ? 'notReceipt' : undefined
}

/**
 * Turns a code read by the camera, pasted or found in a photo into a draft (`POST /v1/invoices/parse`,
 * which removes the buyer's tax ID and country before sending). A code that is not shaped like a
 * receipt's is refused here and never sent.
 */
export function useReceiptReading(onRead: (receipt: ScannedReceipt) => void) {
  const parse = useParseReceipt()
  const [problem, setProblem] = useState<ReadingProblem | null>(null)
  const [decoding, setDecoding] = useState(false)
  // The camera sees the same code several times a second: one already refused is not sent again,
  // and a second code waits until the first one's answer is back.
  const refused = useRef<string | null>(null)
  const busy = useRef(false)

  async function read(text: string, source: CodeSource) {
    if (busy.current || (source === 'camera' && text === refused.current)) {
      return
    }
    if (!looksLikeReceipt(text)) {
      refused.current = text
      setProblem({ source, kind: 'notReceipt' })
      return
    }
    busy.current = true
    setProblem(null)
    try {
      const receipt = await parse.mutateAsync(text)
      refused.current = null
      onRead(receipt)
    } catch (error) {
      const kind = refusal(error)
      if (kind === undefined) {
        // No answer, or an unexpected one: the same code may be read again.
        setProblem({ source, kind: 'failed', error })
      } else {
        refused.current = text
        setProblem({ source, kind })
      }
    } finally {
      busy.current = false
    }
  }

  /** Reads the code in a picked photo, on the device: the photo itself is never sent. */
  async function readPhoto(file: File) {
    setProblem(null)
    setDecoding(true)
    let text: string | null
    try {
      let bitmap: ImageBitmap
      try {
        bitmap = await createImageBitmap(file)
      } catch {
        setProblem({ source: 'photo', kind: 'notImage' })
        return
      }
      try {
        text = await (await qrReader())(bitmap)
      } finally {
        bitmap.close()
      }
    } catch (error) {
      setProblem({ source: 'photo', kind: 'failed', error })
      return
    } finally {
      setDecoding(false)
    }
    if (text === null) {
      setProblem({ source: 'photo', kind: 'noCode' })
      return
    }
    await read(text, 'photo')
  }

  return {
    read,
    readPhoto,
    /** A code is being read from a photo, or sent to the API. */
    busy: decoding || parse.isPending,
    problem,
    clearProblem: () => setProblem(null),
  }
}

export type ReceiptReading = ReturnType<typeof useReceiptReading>

/** What to tell the person about a problem: a title for the camera's banner, and the sentence. */
export function readingMessage(
  problem: ReadingProblem,
  t: TFunction,
): { title?: string; description: string } {
  switch (problem.kind) {
    case 'notReceipt':
      return {
        title: t('receipts.refused.title'),
        description:
          problem.source === 'camera'
            ? t('receipts.refused.camera')
            : t('receipts.refused.text'),
      }
    case 'notSupported':
      return { description: t('receipts.refused.notSupported') }
    case 'notNormal':
      return { description: t('receipts.refused.notNormal') }
    case 'zeroTotal':
      return { description: t('receipts.refused.zeroTotal') }
    case 'noCode':
      return { description: t('receipts.photo.noCode') }
    case 'notImage':
      return { description: t('receipts.photo.notImage') }
    case 'failed':
      return { description: apiErrorMessage(problem.error, t) }
  }
}
