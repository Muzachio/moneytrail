import { zodResolver } from '@hookform/resolvers/zod'
import { useId } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { type Budget, useRemoveBudget, useSetBudget } from '@/api/budgets'
import { FormError } from '@/components/FormError'
import { MoneyInput } from '@/components/MoneyInput'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  Field,
  FieldDescription,
  FieldError,
  FieldLabel,
} from '@/components/ui/field'
import { i18n } from '@/i18n/i18n'
import { CURRENCY } from '@/lib/accounts'
import { formatMonth, formatMonthName, type Month } from '@/lib/dates'
import { returnFocus } from '@/lib/focus'
import { apiErrorMessage, moneyInputMessage } from '@/lib/forms'
import {
  formatMoney,
  type Money,
  moneyInputText,
  parseMoneyInput,
} from '@/lib/money'

/** A category whose limit is set, changed or removed. */
export type BudgetedCategory = {
  categoryId: string
  name: string
  /** What it took this month. */
  spent: Money
  /** This month's limit, when it has one. */
  limit?: Budget['limit']
  /** An archived category keeps its limit or loses it, but gets no new one. */
  archived: boolean
}

/**
 * The limit of one category, from the current month on, as in the design canvas' `Budgets` board:
 * set, changed or removed.
 */
export function BudgetDialog({
  open,
  onOpenChange,
  category,
  month,
  returnFocusTo,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  category: BudgetedCategory
  /** The current month. */
  month: Month
  /** What gets the focus back: the first of them still on the page. */
  returnFocusTo: (HTMLElement | null)[]
}) {
  const { t } = useTranslation()
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        aria-describedby={undefined}
        className="gap-5 p-6 sm:max-w-105"
        onCloseAutoFocus={(event) => returnFocus(event, ...returnFocusTo)}
      >
        <DialogHeader>
          {/* Clear of the close button, however long the category's name is. */}
          <DialogTitle className="pr-6 text-lg leading-snug font-semibold wrap-anywhere">
            {t('budgets.dialog.title', { name: category.name })}
          </DialogTitle>
        </DialogHeader>
        {/* Inside the content, so each opening starts a new form. */}
        <BudgetForm
          category={category}
          month={month}
          onSaved={() => onOpenChange(false)}
        />
      </DialogContent>
    </Dialog>
  )
}

const budgetSchema = z.object({
  // What was typed, as minor units above zero.
  limit: z.string().transform((text, context) => {
    const parsed = parseMoneyInput(text, CURRENCY)
    if (parsed.ok && parsed.amountMinor > 0) {
      return parsed.amountMinor
    }
    context.addIssue({
      code: 'custom',
      message: parsed.ok
        ? i18n.t('transactions.form.amountZero')
        : parsed.error === 'empty'
          ? i18n.t('transactions.form.amountRequired')
          : moneyInputMessage(parsed.error, CURRENCY),
    })
    return z.NEVER
  }),
})

function BudgetForm({
  category: { categoryId, name, spent, limit, archived },
  month,
  onSaved,
}: {
  category: BudgetedCategory
  month: Month
  onSaved: () => void
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const setBudget = useSetBudget()
  const removeBudget = useRemoveBudget()
  const ids = { limit: useId(), help: useId(), error: useId() }
  const form = useForm<
    z.input<typeof budgetSchema>,
    unknown,
    z.output<typeof budgetSchema>
  >({
    resolver: zodResolver(budgetSchema),
    defaultValues: {
      limit: limit === undefined ? '' : moneyInputText(limit, language),
    },
  })
  const saving = setBudget.isPending || removeBudget.isPending

  const save = async (change: () => Promise<unknown>) => {
    try {
      await change()
      onSaved()
    } catch (error) {
      form.setError('root.server', { message: apiErrorMessage(error, t) })
    }
  }
  const submit = form.handleSubmit(({ limit }) =>
    save(() =>
      setBudget.mutateAsync({
        categoryId,
        limit: { amountMinor: limit, currency: CURRENCY },
      }),
    ),
  )
  const remove = () => {
    form.clearErrors()
    return save(() => removeBudget.mutateAsync(categoryId))
  }

  return (
    <form onSubmit={submit} noValidate className="flex flex-col gap-5">
      {archived ? (
        <p className="text-muted-foreground">{t('budgets.dialog.archived')}</p>
      ) : (
        <Controller
          name="limit"
          control={form.control}
          render={({ field, fieldState }) => (
            <Field data-invalid={fieldState.invalid}>
              <FieldLabel htmlFor={ids.limit}>
                {t('budgets.dialog.limit')}
              </FieldLabel>
              <MoneyInput
                {...field}
                id={ids.limit}
                currency={CURRENCY}
                className="h-10"
                aria-invalid={fieldState.invalid}
                aria-describedby={
                  fieldState.invalid ? `${ids.error} ${ids.help}` : ids.help
                }
              />
              <FieldError id={ids.error} errors={[fieldState.error]} />
              <FieldDescription id={ids.help} className="text-[13px]">
                {t('budgets.dialog.from', {
                  month: formatMonth(month, language),
                })}
              </FieldDescription>
            </Field>
          )}
        />
      )}
      <p className="rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70">
        {t('budgets.dialog.spent', {
          name,
          month: formatMonthName(month, language),
          amount: formatMoney(spent, language),
        })}
      </p>
      <FormError form={form} />
      <DialogFooter className="mx-0 mb-0 border-0 bg-transparent p-0">
        {limit !== undefined && (
          <Button
            type="button"
            variant="ghost"
            size="lg"
            className="h-10 text-destructive hover:text-destructive sm:mr-auto"
            disabled={saving}
            onClick={() => void remove()}
          >
            {t('budgets.dialog.remove')}
          </Button>
        )}
        <DialogClose asChild>
          <Button type="button" variant="outline" size="lg" className="h-10">
            {t('common.cancel')}
          </Button>
        </DialogClose>
        {!archived && (
          <Button type="submit" size="lg" className="h-10" disabled={saving}>
            {t('common.save')}
          </Button>
        )}
      </DialogFooter>
    </form>
  )
}
