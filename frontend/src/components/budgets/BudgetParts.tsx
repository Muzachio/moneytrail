import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import type { Budget } from '@/api/budgets'
import { Badge } from '@/components/ui/badge'
import { type BudgetLevel, budgetLevel } from '@/lib/budgets'
import { formatMoney, percentOf } from '@/lib/money'
import { cn } from '@/lib/utils'

/**
 * What was spent of a limit, as a bar: blue, and orange once it went over. Only drawn: the text
 * beside it says the same in words.
 */
export function BudgetBar({
  spent,
  limit,
  mark = false,
  className,
}: Pick<Budget, 'spent' | 'limit'> & {
  /** Marks 80%, where the first alert is sent. */
  mark?: boolean
  className?: string
}) {
  const percent = percentOf(spent, limit) ?? 0
  return (
    <span
      aria-hidden
      className={cn(
        'relative block h-2 rounded-full bg-spending/20',
        className,
      )}
    >
      {spent.amountMinor > 0 && (
        <span
          className={cn(
            'absolute inset-y-0 left-0 rounded-full',
            budgetLevel({ spent, limit }) === 'over'
              ? 'bg-over'
              : 'bg-spending',
          )}
          // At least a sliver, so that a little spending still shows.
          style={{ width: `${Math.min(Math.max(percent, 1), 100)}%` }}
        />
      )}
      {mark && (
        <span className="absolute -inset-y-0.75 left-[80%] w-0.5 rounded-full bg-foreground/65" />
      )}
    </span>
  )
}

/** Orange only past the limit; at it, amber as the app's other notices. */
const levelColours: Record<Exclude<BudgetLevel, 'under'>, string> = {
  over: 'bg-orange-100 text-orange-900 dark:bg-orange-950 dark:text-orange-200',
  reached: 'bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200',
  near: 'bg-muted text-foreground/75',
}

/** How far a budget got, in words: "Over budget", "Limit reached", "Reached 80%"; nothing before. */
export function BudgetBadge({
  budget,
  className,
}: {
  budget: Budget
  className?: string
}) {
  const { t } = useTranslation()
  const level = budgetLevel(budget)
  return (
    level !== 'under' && (
      <LevelBadge level={level} className={className}>
        {t(`budgets.level.${level}`)}
      </LevelBadge>
    )
  )
}

export function LevelBadge({
  level,
  className,
  children,
}: {
  level: Exclude<BudgetLevel, 'under'>
  className?: string
  children: ReactNode
}) {
  return (
    <Badge className={cn(levelColours[level], className)}>{children}</Badge>
  )
}

/** "€31.35 left", or in orange "€22.47 over". */
export function BudgetLeft({
  budget,
  className,
}: {
  budget: Budget
  className?: string
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const { left } = budget
  const over = left.amountMinor < 0
  return (
    <span
      className={cn(
        'whitespace-nowrap tabular-nums',
        over && 'text-over-text',
        className,
      )}
    >
      {over
        ? t('budgets.over', {
            amount: formatMoney(
              { ...left, amountMinor: -left.amountMinor },
              language,
            ),
          })
        : t('budgets.left', { amount: formatMoney(left, language) })}
    </span>
  )
}
