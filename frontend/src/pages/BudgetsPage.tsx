import { Pencil, Target } from 'lucide-react'
import { createElement, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { type Budget, useMonthBudgets } from '@/api/budgets'
import { type Category, useCategories } from '@/api/categories'
import type { CategorySpending } from '@/api/reports'
import {
  BudgetDialog,
  type BudgetedCategory,
} from '@/components/budgets/BudgetDialog'
import {
  BudgetBadge,
  BudgetBar,
  BudgetLeft,
  LevelBadge,
} from '@/components/budgets/BudgetParts'
import { NotificationsCard } from '@/components/budgets/NotificationsCard'
import { LoadFailed, Loading } from '@/components/QueryState'
import { MonthSwitcher } from '@/components/transactions/TransactionFilters'
import { Button } from '@/components/ui/button'
import { useDemo } from '@/demo/mode'
import { CURRENCY } from '@/lib/accounts'
import { budgetTotals, daysToGo, mostUsedFirst } from '@/lib/budgets'
import { categoryIcon, categoryName } from '@/lib/categories'
import {
  apiToday,
  formatMonth,
  formatMonthName,
  type Month,
  monthOf,
} from '@/lib/dates'
import { formatMoney, formatPercent, percentOf } from '@/lib/money'
import { useMonth } from '@/lib/useMonth'
import { useWideScreen } from '@/lib/useWideScreen'
import { cn } from '@/lib/utils'

const card = 'rounded-[14px] border bg-card'

/** Opens the dialog of a category's limit; `opener` gets the focus back when it closes. */
type EditBudget = (category: BudgetedCategory, opener: HTMLElement) => void

/**
 * The Budgets page, as in the design canvas' `Budgets` board: how much of its monthly limit each
 * category has used, the categories without one, and the alerts on this device (ADR-0020,
 * ADR-0022). Only the current month's limits change: a past month keeps the ones it had.
 */
export function BudgetsPage() {
  const { t } = useTranslation()
  const wide = useWideScreen()
  // The API's day, not this device's: it is the API that says which month a new limit starts in.
  const latest = monthOf(apiToday())
  const { month, change } = useMonth(latest)
  const [title, setTitle] = useState<HTMLElement | null>(null)
  // Kept once the dialog closes, so it does not change while it fades out.
  const [editing, setEditing] = useState<BudgetedCategory>()
  const [open, setOpen] = useState(false)
  const [opener, setOpener] = useState<HTMLElement | null>(null)

  const edit: EditBudget = (category, opener) => {
    setOpener(opener)
    setEditing(category)
    setOpen(true)
  }

  return (
    <div className="flex flex-col gap-4 sm:gap-6">
      <div className="flex flex-wrap items-center justify-between gap-4 sm:items-end">
        <div>
          <h1
            ref={setTitle}
            tabIndex={-1}
            className="font-heading text-[1.75rem] leading-tight font-semibold tracking-tight outline-none"
          >
            {t('budgets.title')}
          </h1>
          <p className="mt-1 text-muted-foreground">{t('budgets.lead')}</p>
        </div>
        <MonthSwitcher
          month={month}
          latest={latest}
          onChange={change}
          short={!wide}
        />
      </div>
      <MonthBudgets month={month} latest={latest} wide={wide} onEdit={edit} />
      {editing !== undefined && (
        <BudgetDialog
          open={open}
          onOpenChange={setOpen}
          category={editing}
          month={latest}
          // A category changes list with its first limit, and the button that opened this is gone.
          returnFocusTo={[opener, title]}
        />
      )}
    </div>
  )
}

function MonthBudgets({
  month,
  latest,
  wide,
  onEdit,
}: {
  month: Month
  latest: Month
  wide: boolean
  onEdit: EditBudget
}) {
  const { t } = useTranslation()
  const demo = useDemo()
  const budgets = useMonthBudgets(month)
  const categories = useCategories()

  if (budgets.data === undefined || categories.data === undefined) {
    if (budgets.isError || categories.isError) {
      return (
        <LoadFailed
          onRetry={() => {
            void budgets.refetch()
            void categories.refetch()
          }}
        >
          {t('budgets.loadFailed')}
        </LoadFailed>
      )
    }
    return <Loading>{t('budgets.loading')}</Loading>
  }

  // The month of the data on screen: while another month loads, still the one before.
  const { data } = budgets
  const current = data.month === latest
  const updating = budgets.isPlaceholderData
  const notifications = !demo && <NotificationsCard />
  const withoutBudget = current && (
    <WithoutBudget
      month={data.month}
      budgets={data.budgets}
      spending={data.categories}
      categories={categories.data}
      onEdit={onEdit}
    />
  )

  return (
    <div className="flex flex-wrap items-start gap-4">
      <div
        aria-busy={updating}
        className={cn(
          'flex min-w-0 flex-[7_1_32.5rem] flex-col gap-4 transition-opacity',
          updating && 'opacity-60',
        )}
      >
        {data.budgets.length === 0 ? (
          <NoBudgets month={data.month} current={current} />
        ) : (
          <>
            <Totals
              budgets={data.budgets}
              month={data.month}
              current={current}
            />
            <BudgetList
              budgets={data.budgets}
              categories={categories.data}
              onEdit={current ? onEdit : undefined}
            />
          </>
        )}
        {!wide && withoutBudget}
      </div>
      <div className="flex min-w-0 flex-[5_1_20rem] flex-col gap-4">
        {notifications}
        {wide && withoutBudget}
      </div>
    </div>
  )
}

/** The month as a whole: what its budgets have used together, and how many need attention. */
function Totals({
  budgets,
  month,
  current,
}: {
  budgets: Budget[]
  month: Month
  current: boolean
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  const { spent, limit, over, reached, near } = budgetTotals(budgets)
  const percent = formatPercent(percentOf(spent, limit) ?? 0, language)

  return (
    <section
      aria-labelledby={titleId}
      className={cn(card, 'flex flex-col gap-3 px-5 py-4.5')}
    >
      <h2
        id={titleId}
        className="text-[13px] font-medium text-muted-foreground"
      >
        {t('budgets.total.title')}
      </h2>
      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <p className="tabular-nums">
          <span className="text-2xl font-semibold tracking-tight">
            {formatMoney(spent, language)}
          </span>{' '}
          <span className="text-muted-foreground">
            {t('budgets.total.ofLimit', {
              limit: formatMoney(limit, language),
            })}
          </span>
        </p>
        <div className="flex flex-wrap gap-1.5">
          {over > 0 && (
            <LevelBadge level="over">
              {t('budgets.count.over', { count: over })}
            </LevelBadge>
          )}
          {reached > 0 && (
            <LevelBadge level="reached">
              {t('budgets.count.reached', { count: reached })}
            </LevelBadge>
          )}
          {near > 0 && (
            <LevelBadge level="near">
              {t('budgets.count.near', { count: near })}
            </LevelBadge>
          )}
        </div>
      </div>
      <BudgetBar spent={spent} limit={limit} />
      <p className="text-[13px] text-muted-foreground">
        {current
          ? t('budgets.total.usedToGo', {
              percent,
              month: formatMonthName(month, language),
              count: daysToGo(apiToday()),
            })
          : t('budgets.total.used', { percent })}
      </p>
    </section>
  )
}

function BudgetList({
  budgets,
  categories,
  onEdit,
}: {
  budgets: Budget[]
  categories: Category[]
  /** Left out for a past month, whose limits no longer change. */
  onEdit?: EditBudget
}) {
  const { t } = useTranslation()
  const titleId = useId()
  return (
    <section aria-labelledby={titleId} className={card}>
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 border-b px-4 py-3.5 sm:px-5">
        <h2 id={titleId} className="text-[15px] font-semibold">
          {t('budgets.list.title')}
        </h2>
        <p className="text-[13px] text-muted-foreground">
          {t('budgets.list.order')}
        </p>
      </div>
      <ul>
        {mostUsedFirst(budgets).map((budget) => (
          <BudgetRow
            key={budget.categoryId}
            budget={budget}
            archived={
              categories.find(({ id }) => id === budget.categoryId)?.archived ??
              false
            }
            onEdit={onEdit}
          />
        ))}
      </ul>
      <p className="border-t px-4 py-3 text-[13px] text-muted-foreground sm:px-5">
        {t('budgets.list.mark')}
        {onEdit === undefined && ` ${t('budgets.list.past')}`}
      </p>
    </section>
  )
}

function BudgetRow({
  budget,
  archived,
  onEdit,
}: {
  budget: Budget
  archived: boolean
  onEdit?: EditBudget
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const wide = useWideScreen()
  const { categoryId, spent, limit } = budget
  const name = categoryName(budget, t)

  return (
    <li className="flex items-center gap-1 border-b px-4 py-3.5 last:border-b-0 sm:gap-3 sm:px-5">
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2.5 sm:gap-3">
          <span className="grid size-8 flex-none place-items-center rounded-[10px] bg-muted text-foreground/75 sm:size-9">
            {createElement(categoryIcon(budget), {
              'aria-hidden': true,
              className: 'size-4.5',
            })}
          </span>
          <div className="min-w-0 flex-1">
            <div className="flex items-center justify-between gap-3">
              <span className="flex min-w-0 items-center gap-2">
                <span title={name} className="truncate font-medium">
                  {name}
                </span>
                {wide && <BudgetBadge budget={budget} />}
              </span>
              <BudgetLeft
                budget={budget}
                className="text-sm font-semibold sm:text-base"
              />
            </div>
            <div className="flex justify-between gap-3 text-[13px] text-muted-foreground tabular-nums">
              <span>
                {t('budgets.spentOf', {
                  spent: formatMoney(spent, language),
                  limit: formatMoney(limit, language),
                })}
              </span>
              <span>
                {formatPercent(percentOf(spent, limit) ?? 0, language)}
              </span>
            </div>
            {/* On a phone, "Limite atingido" does not fit between the name and what is left. */}
            {!wide && <BudgetBadge budget={budget} className="mt-1" />}
          </div>
        </div>
        <BudgetBar spent={spent} limit={limit} mark className="mt-2.5" />
      </div>
      {onEdit !== undefined && (
        <Button
          variant="ghost"
          size="icon-lg"
          className="-mr-2 size-10 text-muted-foreground sm:mr-0"
          aria-label={t('budgets.change', { name })}
          onClick={(event) =>
            onEdit(
              { categoryId, name, spent, limit, archived },
              event.currentTarget,
            )
          }
        >
          <Pencil aria-hidden />
        </Button>
      )}
    </li>
  )
}

/** The expense categories in use without a limit, the most spent first, each with a way to set one. */
function WithoutBudget({
  month,
  budgets,
  spending,
  categories,
  onEdit,
}: {
  month: Month
  budgets: Budget[]
  spending: CategorySpending[]
  categories: Category[]
  onEdit: EditBudget
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  const budgeted = new Set(budgets.map(({ categoryId }) => categoryId))
  const nothing = { amountMinor: 0, currency: CURRENCY }
  const rows = categories
    .filter(
      ({ id, kind, archived }) =>
        kind === 'EXPENSE' && !archived && !budgeted.has(id),
    )
    .map((category) => ({
      category,
      spent:
        spending.find(({ categoryId }) => categoryId === category.id)
          ?.spending ?? nothing,
    }))
    .sort((a, b) => b.spent.amountMinor - a.spent.amountMinor)

  if (rows.length === 0) {
    return null
  }
  return (
    <section aria-labelledby={titleId} className={card}>
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 border-b px-4 py-3.5 sm:px-5">
        <h2 id={titleId} className="text-[15px] font-semibold">
          {t('budgets.none.title')}
        </h2>
        <p className="text-[13px] text-muted-foreground">
          {t('budgets.none.spentIn', {
            month: formatMonthName(month, language),
          })}
        </p>
      </div>
      <ul>
        {rows.map(({ category, spent }) => {
          const name = categoryName(category, t)
          return (
            <li
              key={category.id}
              className="flex min-h-14 items-center gap-3 border-b px-4 py-2 last:border-b-0 sm:px-5"
            >
              {createElement(categoryIcon(category), {
                'aria-hidden': true,
                className: 'size-4.5 flex-none text-foreground/75',
              })}
              <span
                title={name}
                className="min-w-0 flex-1 truncate font-medium"
              >
                {name}
              </span>
              <span className="text-muted-foreground tabular-nums">
                {formatMoney(spent, language)}
              </span>
              <Button
                variant="outline"
                size="lg"
                aria-label={t('budgets.none.setFor', { name })}
                onClick={(event) =>
                  onEdit(
                    { categoryId: category.id, name, spent, archived: false },
                    event.currentTarget,
                  )
                }
              >
                {t('budgets.none.set')}
              </Button>
            </li>
          )
        })}
      </ul>
    </section>
  )
}

/** A month without budgets: what they are for, or that this past month had none. */
function NoBudgets({ month, current }: { month: Month; current: boolean }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  return (
    <section
      aria-labelledby={titleId}
      className="flex flex-col items-center gap-1 rounded-xl border border-dashed bg-card px-6 py-10 text-center"
    >
      <span className="grid size-10 place-items-center rounded-[10px] bg-muted text-foreground/80">
        <Target aria-hidden className="size-5" />
      </span>
      <h2 id={titleId} className="mt-2 font-semibold">
        {current
          ? t('budgets.empty.title')
          : t('budgets.empty.past', { month: formatMonth(month, language) })}
      </h2>
      {current && (
        <p className="max-w-md text-muted-foreground">
          {t('budgets.empty.description')}
        </p>
      )}
    </section>
  )
}
