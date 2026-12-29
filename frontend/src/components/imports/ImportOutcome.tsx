import { CircleCheck } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import type { StatementImport } from '@/api/imports'
import { StepTitle } from '@/components/imports/ImportParts'
import { Button } from '@/components/ui/button'
import { formatDateTime, type Month } from '@/lib/dates'
import { importPath } from '@/lib/imports'

/** While the API records the rows: all of them or none, so it has no part done to tell. */
export function RecordingImport() {
  const { t } = useTranslation()
  const titleId = useId()
  return (
    <div
      role="status"
      className="flex flex-col gap-4 rounded-[14px] border bg-card p-6"
    >
      <p id={titleId} className="text-lg font-semibold">
        {t('imports.recording.title')}
      </p>
      <div
        role="progressbar"
        aria-labelledby={titleId}
        className="h-2 overflow-hidden rounded-full bg-muted"
      >
        <div className="h-full w-1/3 animate-[import-progress_1.4s_ease-in-out_infinite] rounded-full bg-primary motion-reduce:w-full motion-reduce:animate-pulse" />
      </div>
      <p className="text-muted-foreground">{t('imports.recording.text')}</p>
    </div>
  )
}

/** What became of the statement's rows, right after the import or whenever it is opened again. */
export function RecordedImport({
  statement,
  report,
  accountName,
  month,
}: {
  statement: StatementImport
  report: NonNullable<StatementImport['report']>
  accountName: string
  /** Where its latest transaction is; unknown when the import is opened again later. */
  month: Month | undefined
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const { accountId } = statement
  const transactions = new URLSearchParams({ account: accountId })
  if (month !== undefined) {
    transactions.set('month', month)
  }
  return (
    <section className="flex flex-col gap-5 rounded-[14px] border bg-card p-4 sm:p-6">
      <div className="flex items-start gap-3">
        <CircleCheck
          aria-hidden
          className="mt-0.5 size-6 flex-none text-income-text"
        />
        <div className="flex min-w-0 flex-col gap-1">
          <StepTitle>
            {t('imports.done.title', {
              count: report.recorded,
              account: accountName,
            })}
          </StepTitle>
          <p className="text-[13px] text-muted-foreground">
            {formatDateTime(statement.createdAt, language)}
          </p>
        </div>
      </div>
      <dl className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {(['recorded', 'importedBefore', 'leftOut', 'unreadable'] as const).map(
          (count) => (
            <div
              key={count}
              className="flex flex-col-reverse justify-end gap-0.5 rounded-xl bg-muted/60 px-4 py-3"
            >
              <dt className="text-[13px] text-muted-foreground">
                {t(`imports.done.${count}`)}
              </dt>
              <dd className="text-xl font-semibold tabular-nums">
                {report[count]}
              </dd>
            </div>
          ),
        )}
      </dl>
      <p className="text-muted-foreground">{t('imports.done.text')}</p>
      <div className="flex flex-wrap justify-end gap-2">
        <Button asChild variant="outline" size="lg" className="h-10 px-4">
          <Link to={importPath(accountId)}>{t('imports.done.another')}</Link>
        </Button>
        <Button asChild size="lg" className="h-10 px-4">
          <Link to={{ pathname: '/transactions', search: `?${transactions}` }}>
            {t('imports.done.see')}
          </Link>
        </Button>
      </div>
    </section>
  )
}
