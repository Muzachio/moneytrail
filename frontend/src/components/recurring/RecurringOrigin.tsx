import { ArrowRight, Repeat } from 'lucide-react'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { useRecurringRule } from '@/api/recurring'
import type { Transaction } from '@/api/transactions'
import { LoadFailed, Loading } from '@/components/QueryState'
import { formatDay } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import { cadence, longDay, ruleLocation } from '@/lib/recurring'

/** Marks, in a list, a transaction recorded by a recurring rule. */
export function RecurringMark({ transaction }: { transaction: Transaction }) {
  const { t } = useTranslation()
  if (transaction.origin?.kind !== 'RECURRING_RULE') {
    return null
  }
  return (
    <Repeat
      role="img"
      aria-label={t('transactions.fromRule')}
      className="size-3.5 flex-none text-muted-foreground"
    />
  )
}

/**
 * The rule a transaction was recorded by, in its detail, as in the design canvas' "Where a
 * transaction came from": what the rule is called, when it repeats and its next one, with a link to
 * it in the Recurring tab. The rule as it is now: it may have changed since it recorded this one.
 */
export function RecurringOrigin({ ruleId }: { ruleId: string }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const rule = useRecurringRule(ruleId)
  const titleId = useId()

  let content
  if (rule.isPending) {
    content = <Loading>{t('recurring.origin.loading')}</Loading>
  } else if (rule.isError) {
    content = (
      <LoadFailed onRetry={() => void rule.refetch()}>
        {`${t('recurring.origin.loadFailed')} ${apiErrorMessage(rule.error, t)}`}
      </LoadFailed>
    )
  } else {
    const found = rule.data
    const rows: [string, string][] = [
      [t('recurring.origin.rule'), found.description],
      [t('recurring.origin.repeats'), cadence(found, language, t)],
    ]
    if (found.status === 'ACTIVE' && found.nextOn !== undefined) {
      rows.push([
        t('recurring.origin.nextOne'),
        longDay(found.nextOn, language),
      ])
    } else if (found.status === 'PAUSED') {
      rows.push([t('recurring.origin.state'), t('recurring.origin.paused')])
    } else if (found.endsOn !== undefined) {
      rows.push([
        t('recurring.origin.endedOn'),
        formatDay(found.endsOn, language, {
          day: 'numeric',
          month: 'long',
          year: 'numeric',
        }),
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
          {t('recurring.origin.note')}
        </p>
        <Link
          to={ruleLocation(found.id)}
          className="inline-flex items-center gap-1.5 self-start rounded-sm text-[13px] font-semibold underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50"
        >
          {t('recurring.origin.open')}
          <ArrowRight aria-hidden className="size-3.5" />
        </Link>
      </div>
    )
  }

  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2">
      <h3 id={titleId} className="flex items-center gap-2 font-semibold">
        <Repeat aria-hidden className="size-4 text-foreground/70" />
        {t('recurring.origin.title')}
      </h3>
      {content}
    </section>
  )
}
