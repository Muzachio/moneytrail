import { useTranslation } from 'react-i18next'
import type { Budget } from '@/api/budgets'
import { BudgetBar, BudgetLeft } from '@/components/budgets/BudgetParts'
import { CardLink, SummaryCard } from '@/components/summary/SummaryCard'
import { budgetTotals, mostUsedFirst } from '@/lib/budgets'
import { categoryIcon, categoryName } from '@/lib/categories'
import type { Month } from '@/lib/dates'
import { formatMoney } from '@/lib/money'
import { cn } from '@/lib/utils'

/** As the summary's other cards on a phone. */
const phoneCard = 'gap-3 rounded-2xl p-4'

/**
 * The month's budgets, as in the design canvas' phone summary: each category's spending drawn
 * against its limit, and what is left of it, the most used first. On a wide screen, side by side.
 */
export function BudgetsCard({
  budgets,
  month,
  wide,
}: {
  budgets: Budget[]
  /** Left out for the current month, which the page of the budgets opens at. */
  month?: Month
  wide: boolean
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const { spent, limit, over } = budgetTotals(budgets)

  return (
    <SummaryCard
      title={t('budgets.title')}
      description={[
        t('budgets.spentOf', {
          spent: formatMoney(spent, language),
          limit: formatMoney(limit, language),
        }),
        ...(over > 0 ? [t('budgets.count.over', { count: over })] : []),
      ].join(' · ')}
      action={
        <CardLink
          to={{
            pathname: '/budgets',
            search: month === undefined ? '' : `?month=${month}`,
          }}
        >
          {t('summary.seeAll')}
        </CardLink>
      }
      className={wide ? undefined : phoneCard}
    >
      <ul
        className={cn(
          'grid gap-3',
          wide &&
            'grid-cols-[repeat(auto-fit,minmax(18rem,1fr))] gap-x-8 gap-y-4',
        )}
      >
        {mostUsedFirst(budgets).map((budget) => {
          const Icon = categoryIcon(budget)
          const name = categoryName(budget, t)
          return (
            <li
              key={budget.categoryId}
              className="grid grid-cols-[1.75rem_minmax(0,1fr)_auto] items-center gap-x-2.5 gap-y-1.5"
            >
              <span className="row-span-2 grid size-7 place-items-center rounded-lg bg-muted text-foreground/75">
                <Icon aria-hidden className="size-4" />
              </span>
              <span title={name} className="truncate font-medium">
                {name}
              </span>
              <span className="text-[13px] font-medium">
                <BudgetLeft budget={budget} />
                {/* What the bar draws, for who does not see it. */}
                <span className="sr-only">
                  {', '}
                  {t('budgets.spentOf', {
                    spent: formatMoney(budget.spent, language),
                    limit: formatMoney(budget.limit, language),
                  })}
                </span>
              </span>
              <BudgetBar
                spent={budget.spent}
                limit={budget.limit}
                className="col-span-2 col-start-2 h-1.5"
              />
            </li>
          )
        })}
      </ul>
    </SummaryCard>
  )
}

/**
 * The way to the budgets on a phone, whose tabs do not have them, for who has none: at the end of
 * the summary, after what the person came to see.
 */
export function NoBudgetsCard() {
  const { t } = useTranslation()
  return (
    <SummaryCard
      title={t('budgets.title')}
      action={<CardLink to="/budgets">{t('summary.budgets.set')}</CardLink>}
      className={phoneCard}
    >
      <p className="text-muted-foreground">{t('summary.budgets.none')}</p>
    </SummaryCard>
  )
}
