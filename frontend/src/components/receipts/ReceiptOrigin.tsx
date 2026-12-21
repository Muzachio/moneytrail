import { ReceiptText } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { useReceipt } from '@/api/invoices'
import type { Transaction } from '@/api/transactions'
import { LoadFailed, Loading } from '@/components/QueryState'
import { formatDay } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import { formatMoney } from '@/lib/money'
import { formatTaxId } from '@/lib/receiptQr'
import { documentName } from '@/lib/receipts'
import { cn } from '@/lib/utils'

/** Marks, in a list, a transaction recorded from a scanned receipt. */
export function ReceiptMark({ transaction }: { transaction: Transaction }) {
  const { t } = useTranslation()
  if (transaction.origin?.kind !== 'RECEIPT') {
    return null
  }
  return (
    <ReceiptText
      role="img"
      aria-label={t('transactions.fromReceipt')}
      className="size-3.5 flex-none text-muted-foreground"
    />
  )
}

/**
 * The receipt a transaction was recorded from, in its detail, as in the design canvas' "Where a
 * transaction came from": the shop's tax ID, the document, its VAT and its total, as the code gave
 * them, whatever the transaction says now.
 */
export function ReceiptOrigin({
  receiptId,
  transaction,
}: {
  receiptId: string
  transaction: Transaction
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const receipt = useReceipt(receiptId)
  const titleId = useId()

  let content
  if (receipt.isPending) {
    content = <Loading>{t('receipts.origin.loading')}</Loading>
  } else if (receipt.isError) {
    content = (
      <LoadFailed onRetry={() => void receipt.refetch()}>
        {`${t('receipts.origin.loadFailed')} ${apiErrorMessage(receipt.error, t)}`}
      </LoadFailed>
    )
  } else {
    const found = receipt.data
    const mono = 'font-mono text-[13px]'
    const rows: [string, string, string?][] = [
      [t('receipts.origin.taxId'), formatTaxId(found.merchantTaxId), mono],
      [
        t('receipts.origin.document'),
        documentName(found.documentType, found.documentId, t),
      ],
      [t('receipts.origin.atcud'), found.atcud, mono],
      [t('receipts.origin.tax'), formatMoney(found.tax, language)],
      [t('receipts.origin.total'), formatMoney(found.total, language)],
    ]
    // The person may have saved it on another day than the receipt's, paid by card the day after.
    if (found.issuedOn !== transaction.occurredOn) {
      rows.push([
        t('receipts.origin.issuedOn'),
        formatDay(found.issuedOn, language, {
          day: 'numeric',
          month: 'long',
          year: 'numeric',
        }),
      ])
    }
    content = (
      <div className="flex flex-col gap-3 rounded-xl border bg-muted/40 px-4 py-3.5">
        <dl className="grid grid-cols-[7rem_minmax(0,1fr)] gap-x-3 gap-y-2">
          {rows.map(([term, value, font]) => (
            <div key={term} className="contents">
              <dt className="text-muted-foreground">{term}</dt>
              <dd
                className={cn('font-medium tabular-nums wrap-anywhere', font)}
              >
                {value}
              </dd>
            </div>
          ))}
        </dl>
        <p className="text-[13px] text-foreground/70">
          {t('receipts.origin.note')}
        </p>
      </div>
    )
  }

  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h3 id={titleId} className="flex items-center gap-2 font-semibold">
        <ReceiptText aria-hidden className="size-4 text-foreground/70" />
        {t('receipts.origin.title')}
      </h3>
      {content}
    </section>
  )
}
