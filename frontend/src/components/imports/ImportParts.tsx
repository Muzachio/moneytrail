import { Check } from 'lucide-react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { cn } from '@/lib/utils'

/** The steps of an import, in order, as the design canvas numbers them. */
const steps = ['file', 'columns', 'review', 'done'] as const

export type ImportStep = (typeof steps)[number]

export function Stepper({ current }: { current: ImportStep }) {
  const { t } = useTranslation()
  const at = steps.indexOf(current)
  return (
    <ol
      aria-label={t('imports.steps.label')}
      className="flex flex-wrap items-center gap-x-3 gap-y-2 text-[13px] sm:gap-x-4"
    >
      {steps.map((step, index) => {
        const done = index < at || current === 'done'
        return (
          <li
            key={step}
            aria-current={step === current ? 'step' : undefined}
            className={cn(
              'flex items-center gap-2',
              step === current ? 'font-semibold' : 'text-muted-foreground',
            )}
          >
            <span
              aria-hidden
              className={cn(
                'grid size-6 flex-none place-items-center rounded-full border text-xs font-semibold tabular-nums',
                (done || step === current) &&
                  'border-primary bg-primary text-primary-foreground',
              )}
            >
              {done ? <Check className="size-3.5" /> : index + 1}
            </span>
            {t(`imports.steps.${step}`)}
          </li>
        )
      })}
    </ol>
  )
}

const focusOnMount = (element: HTMLElement | null) => element?.focus()

/**
 * The title of a step the person was taken to. It takes the focus as it appears: the button they
 * pressed is gone with its step, and a screen reader would say nothing.
 */
export function StepTitle({ children }: { children: string }) {
  return (
    <h2
      ref={focusOnMount}
      tabIndex={-1}
      className="scroll-mt-24 text-lg font-semibold outline-none"
    >
      {children}
    </h2>
  )
}

export function Problem({ children }: { children: ReactNode }) {
  return (
    <p
      role="alert"
      className="rounded-lg bg-destructive/10 px-3 py-2.5 text-sm text-destructive"
    >
      {children}
    </p>
  )
}

const tones = {
  strong: 'bg-primary text-primary-foreground',
  plain: 'bg-muted text-foreground/75',
  warning: 'bg-amber-500/15 text-taken-text',
}

/** A count over the rows: "5 imported before, skipped". */
export function Chip({
  tone = 'plain',
  children,
}: {
  tone?: keyof typeof tones
  children: string
}) {
  return (
    <span
      className={cn(
        'rounded-full px-2.5 py-1 text-[13px] font-medium',
        tones[tone],
      )}
    >
      {children}
    </span>
  )
}
