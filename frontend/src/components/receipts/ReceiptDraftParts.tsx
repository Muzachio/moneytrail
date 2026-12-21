import { ReceiptText, TriangleAlert } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import type { ReceiptRecording, ScannedReceipt } from '@/api/invoices'
import { useTransaction } from '@/api/transactions'
import { Button } from '@/components/ui/button'
import { formatDay } from '@/lib/dates'
import { formatMoney } from '@/lib/money'
import { formatTaxId } from '@/lib/receiptQr'
import { documentName, rememberedName } from '@/lib/receipts'
import { formatTransactionAmount } from '@/lib/transactions'

/**
 * The receipt a transaction is being made from, at the top of its dialog, as in the design canvas:
 * the shop, the document and what the code says it cost, with a way to scan another one.
 */
export function ReceiptSummary({
  receipt,
  onScanAgain,
}: {
  receipt: ScannedReceipt
  onScanAgain: () => void
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const { draft } = receipt
  return (
    <section
      aria-label={t('receipts.form.label')}
      className="grid grid-cols-[2.5rem_minmax(0,1fr)_auto] items-center gap-x-3 rounded-xl border bg-muted/40 px-3.5 py-3"
    >
      <span className="grid size-10 place-items-center rounded-[10px] border bg-background text-foreground/75">
        <ReceiptText aria-hidden className="size-4.5" />
      </span>
      <span className="min-w-0">
        <span className="block truncate font-semibold">
          {rememberedName(draft) ??
            t('receipts.newShop', {
              taxId: formatTaxId(draft.merchantTaxId),
            })}
        </span>
        <span className="block text-[13px] text-muted-foreground">
          {documentName(draft.documentType, draft.documentId, t)}
        </span>
        <span className="block text-[13px] text-muted-foreground tabular-nums">
          {t('receipts.totals', {
            total: formatMoney(draft.amount, language),
            tax: formatMoney(draft.tax, language),
          })}
        </span>
      </span>
      {/* Inside the transaction's form: a plain button, which must not submit it. */}
      <Button
        type="button"
        variant="outline"
        size="lg"
        className="h-9"
        onClick={onScanAgain}
      >
        {t('receipts.scanAgain')}
      </Button>
    </section>
  )
}

/**
 * Said before saving: this receipt's transaction is in effect, so the API would refuse it until that
 * transaction is reversed. Names the transaction, once it is loaded, and links to it.
 */
export function AlreadyRecorded({
  recording,
  short = false,
  onOpen,
}: {
  recording: ReceiptRecording
  /** The phone's sheet: a shorter title, and the link as a button of its own instead. */
  short?: boolean
  /** Called as the link is followed, to close what it is shown in. */
  onOpen?: () => void
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const recorded = useTransaction(recording.transactionId).data?.transaction

  return (
    <div
      role="status"
      className="flex flex-col gap-1.5 rounded-xl border border-amber-300 bg-amber-50 px-3.5 py-3 text-amber-900"
    >
      <p className="flex items-center gap-2 font-semibold">
        <TriangleAlert aria-hidden className="size-4 flex-none" />
        {short ? t('receipts.already.phoneTitle') : t('receipts.already.title')}
      </p>
      <p className="text-[13px]">
        {recorded !== undefined &&
          `${t('receipts.already.description', {
            day: formatDay(recorded.occurredOn, language, {
              weekday: 'long',
              day: 'numeric',
              month: 'long',
            }),
            description: recorded.description,
            amount: formatTransactionAmount(recorded, language),
          })} `}
        {t('receipts.already.reverseFirst')}
      </p>
      {!short && (
        <Link
          to={`/transactions/${recording.transactionId}`}
          onClick={onOpen}
          className="self-start text-[13px] font-semibold underline underline-offset-3"
        >
          {t('receipts.already.open')}
        </Link>
      )}
    </div>
  )
}
