import { Repeat } from 'lucide-react'
import { useId } from 'react'
import { Controller, useWatch } from 'react-hook-form'
import { useTranslation } from 'react-i18next'
import type { RecurringRule } from '@/api/recurring'
import type { TransactionFormApi } from '@/components/transactions/TransactionDialog'
import {
  Field,
  FieldError,
  FieldLabel,
  FieldLegend,
  FieldSet,
} from '@/components/ui/field'
import { Input } from '@/components/ui/input'
import { apiToday, formatDay, isDay } from '@/lib/dates'
import {
  cadence,
  frequencies,
  savingSummary,
  type Schedule,
} from '@/lib/recurring'

const repeatOptions = ['NEVER', ...frequencies] as const

/**
 * The Repeat section of the new-transaction dialog, as in the design canvas' "RepeatTransaction":
 * never, weekly, monthly or yearly from the transaction's date, with an optional last date, and
 * what saving it records at once. Editing a rule, it shows when the rule repeats, which never
 * changes, and its end, which can.
 */
export function RepeatFields({
  control,
  register,
  rule,
}: {
  control: TransactionFormApi['control']
  register: TransactionFormApi['register']
  /** The rule being edited; a new transaction when absent. */
  rule?: RecurringRule
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const repeat = useWatch({ control, name: 'repeat' })
  const occurredOn = useWatch({ control, name: 'occurredOn' })
  const ends = useWatch({ control, name: 'ends' })
  const endsOn = useWatch({ control, name: 'endsOn' })
  const ids = { ends: useId(), endsOn: useId(), endsOnError: useId() }

  const frequency = rule?.frequency ?? (repeat === 'NEVER' ? undefined : repeat)
  const startsOn = rule?.startsOn ?? occurredOn
  const schedule: Schedule | undefined =
    frequency !== undefined && isDay(startsOn)
      ? {
          frequency,
          startsOn,
          // Until the last date is one that fits, the summary leaves it out.
          ...(ends === 'date' &&
            isDay(endsOn) &&
            endsOn >= startsOn && { endsOn }),
        }
      : undefined

  return (
    <FieldSet className="gap-2.5 border-t pt-4">
      <FieldLegend variant="label" className="mb-0">
        {rule === undefined
          ? t('recurring.form.repeat')
          : t('recurring.form.repeats')}
      </FieldLegend>
      {rule === undefined ? (
        <div className="grid grid-cols-4 gap-0.5 rounded-[10px] bg-muted p-[3px]">
          {repeatOptions.map((option) => (
            <label
              key={option}
              className="flex h-8.5 cursor-pointer items-center justify-center rounded-lg font-medium text-muted-foreground transition-colors has-checked:bg-background has-checked:text-foreground has-checked:shadow-xs has-focus-visible:ring-3 has-focus-visible:ring-ring/50"
            >
              <input
                type="radio"
                value={option}
                className="sr-only"
                {...register('repeat')}
              />
              {option === 'NEVER'
                ? t('recurring.form.never')
                : t(`recurring.form.frequencies.${option}`)}
            </label>
          ))}
        </div>
      ) : (
        <p className="text-[13px] text-foreground/70">
          {t('recurring.form.since', {
            cadence: cadence(rule, language, t),
            date: formatDay(rule.startsOn, language, {
              day: 'numeric',
              month: 'long',
              year: 'numeric',
            }),
          })}
        </p>
      )}

      {frequency !== undefined && (
        <>
          {rule === undefined && schedule !== undefined && (
            <p className="text-[13px] text-foreground/70">
              {`${cadence(schedule, language, t)}.`}
            </p>
          )}
          <div className="flex flex-wrap items-center gap-2">
            <span
              id={ids.ends}
              className="mr-1 text-[13px] font-medium text-foreground/70"
            >
              {t('recurring.form.ends')}
            </span>
            <div
              role="radiogroup"
              aria-labelledby={ids.ends}
              className="flex flex-wrap gap-2"
            >
              {(['never', 'date'] as const).map((option) => (
                <label
                  key={option}
                  className="inline-flex h-9 cursor-pointer items-center rounded-full border bg-background px-3 font-medium transition-colors hover:bg-muted/60 has-checked:border-primary has-checked:bg-primary has-checked:text-primary-foreground has-focus-visible:ring-3 has-focus-visible:ring-ring/50"
                >
                  <input
                    type="radio"
                    value={option}
                    className="sr-only"
                    {...register('ends')}
                  />
                  {option === 'never'
                    ? t('recurring.form.endsNever')
                    : t('recurring.form.endsOnDate')}
                </label>
              ))}
            </div>
          </div>
          {ends === 'date' && (
            <Controller
              name="endsOn"
              control={control}
              render={({ field, fieldState }) => (
                <Field data-invalid={fieldState.invalid} className="gap-1.5">
                  <FieldLabel htmlFor={ids.endsOn}>
                    {t('recurring.form.lastDate')}
                  </FieldLabel>
                  <Input
                    {...field}
                    id={ids.endsOn}
                    type="date"
                    aria-invalid={fieldState.invalid}
                    aria-describedby={
                      fieldState.invalid ? ids.endsOnError : undefined
                    }
                    className="h-10"
                  />
                  <FieldError
                    id={ids.endsOnError}
                    errors={[fieldState.error]}
                  />
                </Field>
              )}
            />
          )}
          {rule === undefined && schedule !== undefined && (
            <p
              role="status"
              className="flex items-start gap-2 rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70"
            >
              <Repeat aria-hidden className="mt-0.5 size-4 flex-none" />
              <span>{savingSummary(schedule, apiToday(), language, t)}</span>
            </p>
          )}
        </>
      )}
    </FieldSet>
  )
}
