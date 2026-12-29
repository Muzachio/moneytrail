import { ArrowRight, FileDown } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { useImport } from '@/api/imports'
import type { Transaction } from '@/api/transactions'
import { LoadFailed, Loading } from '@/components/QueryState'
import { useLedgerNames } from '@/components/transactions/useLedgerNames'
import { formatDateTime } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import { importPath } from '@/lib/imports'

/** Marks, in a list, a transaction imported from a bank's statement. */
export function ImportMark({ transaction }: { transaction: Transaction }) {
  const { t } = useTranslation()
  if (transaction.origin?.kind !== 'IMPORT') {
    return null
  }
  return (
    <FileDown
      role="img"
      aria-label={t('transactions.fromImport')}
      className="size-3.5 flex-none text-muted-foreground"
    />
  )
}

/**
 * The import a transaction came from, in its detail, as in the design canvas' "Where a transaction
 * came from", with a link to its report. Not the file's name nor the row, which the design shows:
 * the API never gets the one and does not keep the other (ADR-0021).
 */
export function ImportOrigin({ importId }: { importId: string }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const source = useImport(importId)
  const names = useLedgerNames()
  const titleId = useId()

  let content
  if (source.isPending) {
    content = <Loading>{t('imports.origin.loading')}</Loading>
  } else if (source.isError) {
    content = (
      <LoadFailed onRetry={() => void source.refetch()}>
        {`${t('imports.origin.loadFailed')} ${apiErrorMessage(source.error, t)}`}
      </LoadFailed>
    )
  } else {
    const { id, accountId, createdAt, report } = source.data
    const rows: [string, string][] = [
      [t('imports.origin.into'), names.accountName(accountId)],
      [t('imports.origin.importedOn'), formatDateTime(createdAt, language)],
    ]
    if (report !== undefined) {
      rows.push([
        t('imports.origin.together'),
        t('imports.origin.transactions', { count: report.recorded }),
      ])
    }
    content = (
      <div className="flex flex-col gap-3 rounded-xl border bg-muted/40 px-4 py-3.5">
        <dl className="grid grid-cols-[7rem_minmax(0,1fr)] gap-x-3 gap-y-2">
          {rows.map(([term, value]) => (
            <div key={term} className="contents">
              <dt className="text-muted-foreground">{term}</dt>
              <dd className="font-medium wrap-anywhere">{value}</dd>
            </div>
          ))}
        </dl>
        <p className="text-[13px] text-foreground/70">
          {t('imports.origin.note')}
        </p>
        <Link
          to={importPath(accountId, id)}
          className="inline-flex items-center gap-1.5 self-start rounded-sm text-[13px] font-semibold underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          {t('imports.origin.open')}
          <ArrowRight aria-hidden className="size-3.5" />
        </Link>
      </div>
    )
  }

  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h3 id={titleId} className="flex items-center gap-2 font-semibold">
        <FileDown aria-hidden className="size-4 text-foreground/70" />
        {t('imports.origin.title')}
      </h3>
      {content}
    </section>
  )
}
