import { ChevronLeft, ChevronRight } from 'lucide-react'
import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { Group } from '@/api/groups'
import {
  type GroupCategorySpending,
  type GroupMonthSpending,
  useGroupSpending,
} from '@/api/groupSpending'
import { GroupCategoryIcon } from '@/components/groups/GroupCategoryIcon'
import { LoadFailed, Loading } from '@/components/QueryState'
import { Button } from '@/components/ui/button'
import { addMonths, formatMonth, type Month, monthOf, today } from '@/lib/dates'
import { expenseCategoryName } from '@/lib/groupExpenses'
import { formatMoney, type Money, percentOf } from '@/lib/money'
import { cn } from '@/lib/utils'

/**
 * Where the group's money went (#133): its spending by category in one month, or since it began, and
 * the signed-in person's share of each. A table, so every number is written out in its row; the bars,
 * each as long as its category's part of the largest one, only draw the totals beside them. Since the
 * group began, a second table gives each month.
 */
export function GroupSpending({
  group,
  className,
}: {
  group: Group
  className?: string
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  const thisMonth = monthOf(today())
  // `null`: since the group began.
  const [month, setMonth] = useState<Month | null>(thisMonth)
  const [lastMonth, setLastMonth] = useState<Month>(thisMonth)
  const report = useGroupSpending(group.id, month)
  const period =
    month === null ? t('groupSpending.allTime') : formatMonth(month, language)

  const showMonth = (next: Month) => {
    setLastMonth(next)
    setMonth(next)
  }

  return (
    <section
      aria-labelledby={titleId}
      className={cn(
        'flex flex-col gap-3 rounded-[14px] border bg-card px-5 pt-4.5 pb-5',
        className,
      )}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id={titleId} className="text-[15px] font-semibold">
          {t('groupSpending.title')}
        </h2>
        <Button
          variant="outline"
          size="sm"
          aria-pressed={month === null}
          onClick={() => setMonth(month === null ? lastMonth : null)}
        >
          {t('groupSpending.allTime')}
        </Button>
      </div>
      {month !== null && (
        <div className="flex items-center justify-between gap-2">
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={t('groupSpending.previous')}
            onClick={() => showMonth(addMonths(month, -1))}
          >
            <ChevronLeft aria-hidden />
          </Button>
          <span
            className="inline-block font-medium first-letter:uppercase"
            aria-live="polite"
          >
            {period}
          </span>
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={t('groupSpending.next')}
            disabled={month >= thisMonth}
            onClick={() => showMonth(addMonths(month, 1))}
          >
            <ChevronRight aria-hidden />
          </Button>
        </div>
      )}
      {report.isPending ? (
        <Loading>{t('groupSpending.loading')}</Loading>
      ) : report.isError ? (
        <LoadFailed onRetry={() => void report.refetch()}>
          {t('groupSpending.loadFailed')}
        </LoadFailed>
      ) : (
        <div
          className={cn(
            'flex flex-col gap-4 transition-opacity',
            // Another period loading: the last one stays, dimmed.
            report.isPlaceholderData && 'opacity-60',
          )}
        >
          <p className="text-foreground/75">
            {t('groupSpending.total', {
              spending: formatMoney(report.data.spending, language),
              share: formatMoney(report.data.myShare, language),
            })}
          </p>
          {report.data.categories.length === 0 ? (
            <p className="text-muted-foreground">
              {month === null
                ? t('groupSpending.emptyAllTime')
                : t('groupSpending.empty', { period })}
            </p>
          ) : (
            <CategoryTable
              categories={report.data.categories}
              caption={t('groupSpending.byCategory', { period })}
            />
          )}
          {report.data.month === null && report.data.months.length > 0 && (
            <MonthTable months={report.data.months} />
          )}
        </div>
      )}
    </section>
  )
}

function CategoryTable({
  categories,
  caption,
}: {
  categories: GroupCategorySpending[]
  caption: string
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  // The API lists the largest first: the bars are drawn against it.
  const largest: Money = categories[0].spending

  return (
    <table className="w-full table-fixed border-collapse text-left">
      <caption className="sr-only">{caption}</caption>
      <thead className="text-xs text-muted-foreground">
        <tr>
          <th scope="col" className="pb-1.5 font-medium">
            {t('groupSpending.category')}
          </th>
          <th scope="col" className="w-[5.25rem] pb-1.5 text-right font-medium">
            {t('groupSpending.spent')}
          </th>
          <th scope="col" className="w-[5rem] pb-1.5 text-right font-medium">
            {t('groupSpending.yourShare')}
          </th>
        </tr>
      </thead>
      <tbody>
        {categories.map((category) => {
          const name = expenseCategoryName(category, t)
          return (
            <tr
              key={category.groupCategory?.id ?? category.category}
              className="align-middle"
            >
              <th scope="row" className="py-1.5 pr-3 font-medium">
                <span className="flex min-w-0 items-center gap-2.5">
                  <span className="grid size-7 shrink-0 place-items-center rounded-lg bg-muted text-foreground/75">
                    <GroupCategoryIcon
                      category={category}
                      aria-hidden
                      className="size-4"
                    />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col gap-1">
                    <span title={name} className="truncate">
                      {name}
                    </span>
                    <span aria-hidden className="block h-1.5">
                      <span
                        className="block h-1.5 rounded-r bg-spending"
                        // At least a sliver, so that a small category still shows it has spending.
                        style={{
                          width: `${Math.max(percentOf(category.spending, largest) ?? 0, 1)}%`,
                        }}
                      />
                    </span>
                  </span>
                </span>
              </th>
              <td className="py-1.5 pl-2 text-right font-medium whitespace-nowrap tabular-nums">
                {formatMoney(category.spending, language)}
              </td>
              <td className="py-1.5 pl-3 text-right whitespace-nowrap text-muted-foreground tabular-nums">
                {formatMoney(category.myShare, language)}
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}

function MonthTable({ months }: { months: GroupMonthSpending[] }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'

  return (
    <table className="w-full table-fixed border-collapse text-left">
      <caption className="pb-1.5 text-left text-[13px] font-semibold">
        {t('groupSpending.byMonth')}
      </caption>
      <thead className="text-xs text-muted-foreground">
        <tr>
          <th scope="col" className="pb-1.5 font-medium">
            {t('groupSpending.month')}
          </th>
          <th scope="col" className="w-[5.25rem] pb-1.5 text-right font-medium">
            {t('groupSpending.spent')}
          </th>
          <th scope="col" className="w-[5rem] pb-1.5 text-right font-medium">
            {t('groupSpending.yourShare')}
          </th>
        </tr>
      </thead>
      <tbody>
        {/* Newest first, as the group's lists are. */}
        {months.toReversed().map((row) => (
          <tr key={row.month}>
            <th
              scope="row"
              className="py-1 pr-3 font-normal first-letter:uppercase"
            >
              {formatMonth(row.month, language)}
            </th>
            <td className="py-1 pl-2 text-right whitespace-nowrap tabular-nums">
              {formatMoney(row.spending, language)}
            </td>
            <td className="py-1 pl-3 text-right whitespace-nowrap text-muted-foreground tabular-nums">
              {formatMoney(row.myShare, language)}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
