import { Download, Info } from 'lucide-react'
import { useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useAccounts } from '@/api/accounts'
import { useTransactionsExport } from '@/api/transactions'
import { LoadFailed } from '@/components/QueryState'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Field, FieldLabel } from '@/components/ui/field'
import { Input } from '@/components/ui/input'
import {
  NativeSelect,
  NativeSelectOptGroup,
  NativeSelectOption,
} from '@/components/ui/native-select'
import { formatPeriod, isDay, today } from '@/lib/dates'
import {
  customDays,
  type Days,
  type ExportPeriod,
  exportFileName,
  exportPeriods,
  periodDays,
  saveFile,
} from '@/lib/exports'
import { returnFocus } from '@/lib/focus'
import { cn } from '@/lib/utils'
import { isLanguage } from '@/i18n/language'

type ExportDialogProps = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** The account the page is filtered by, which the dialog starts with. */
  accountId?: string
  /** The button that opened the dialog, which gets the focus back when it closes. */
  returnFocusTo?: HTMLElement | null
}

/**
 * The export dialog of the design canvas (`ExportTransactions`): a period and an account, the first
 * rows of the file the API writes for them, and the download of that same file. The file is in the
 * app's language, which sets its format.
 */
export function ExportDialog({
  open,
  onOpenChange,
  accountId,
  returnFocusTo,
}: ExportDialogProps) {
  const { t } = useTranslation()
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        aria-describedby={undefined}
        className="flex max-h-[calc(100svh-2rem)] flex-col gap-0 p-0 sm:max-w-130"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        <DialogHeader className="px-6 pt-5 pb-1">
          <DialogTitle className="text-lg font-semibold">
            {t('transactions.export.title')}
          </DialogTitle>
        </DialogHeader>
        {/* Inside the content, so each opening starts from this month and the page's account. */}
        <ExportForm
          initialAccountId={accountId}
          onDownloaded={() => onOpenChange(false)}
        />
      </DialogContent>
    </Dialog>
  )
}

/** Why a custom period cannot be exported yet, as a translation key; none when it can. */
function customProblem({ from, to }: Days) {
  if (!isDay(from) || !isDay(to)) {
    return 'transactions.export.daysRequired' as const
  }
  return to < from
    ? ('transactions.export.endsBeforeStart' as const)
    : undefined
}

function ExportForm({
  initialAccountId,
  onDownloaded,
}: {
  initialAccountId?: string
  onDownloaded: () => void
}) {
  const { t, i18n } = useTranslation()
  const language = isLanguage(i18n.resolvedLanguage)
    ? i18n.resolvedLanguage
    : 'en'
  const ids = {
    period: useId(),
    from: useId(),
    to: useId(),
    customError: useId(),
    account: useId(),
    preview: useId(),
  }
  const now = today()
  const [period, setPeriod] = useState<ExportPeriod>('thisMonth')
  const [custom, setCustom] = useState(() => customDays(now))
  const [accountId, setAccountId] = useState(initialAccountId ?? '')
  const accounts = useAccounts()
  const active = (accounts.data ?? []).filter((account) => !account.archived)
  const archived = (accounts.data ?? []).filter((account) => account.archived)

  const days = period === 'custom' ? custom : periodDays(period, now)
  const problem = period === 'custom' ? customProblem(custom) : undefined
  const file = useTransactionsExport(
    {
      from: days.from,
      to: days.to,
      accountId: accountId || undefined,
      language,
    },
    { enabled: problem === undefined },
  )
  const ready = problem === undefined && file.data !== undefined

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-4.5 overflow-y-auto px-6 pt-4 pb-5">
        <div className="flex flex-col gap-1.5">
          <span id={ids.period} className="font-medium">
            {t('transactions.export.period')}
          </span>
          <div
            role="group"
            aria-labelledby={ids.period}
            // Two by two on a phone: four in one row would not fit "Personalizado".
            className="grid grid-cols-2 gap-0.5 rounded-[10px] bg-muted p-0.75 min-[480px]:grid-cols-4"
          >
            {exportPeriods.map((choice) => (
              <button
                key={choice}
                type="button"
                aria-pressed={period === choice}
                onClick={() => setPeriod(choice)}
                className={cn(
                  'h-8.5 rounded-lg text-[13px] font-medium text-muted-foreground transition-colors outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50',
                  period === choice &&
                    'bg-background text-foreground shadow-xs',
                )}
              >
                {t(`transactions.export.periods.${choice}`)}
              </button>
            ))}
          </div>
          {period === 'custom' && (
            <div className="mt-0.5 grid grid-cols-2 gap-2">
              <Field className="gap-1">
                <FieldLabel htmlFor={ids.from} className="text-xs">
                  {t('transactions.export.from')}
                </FieldLabel>
                <Input
                  id={ids.from}
                  type="date"
                  value={custom.from}
                  aria-invalid={problem !== undefined}
                  aria-describedby={
                    problem === undefined ? undefined : ids.customError
                  }
                  onChange={(event) =>
                    setCustom({ ...custom, from: event.target.value })
                  }
                  className="h-10"
                />
              </Field>
              <Field className="gap-1">
                <FieldLabel htmlFor={ids.to} className="text-xs">
                  {t('transactions.export.to')}
                </FieldLabel>
                <Input
                  id={ids.to}
                  type="date"
                  value={custom.to}
                  aria-invalid={problem !== undefined}
                  aria-describedby={
                    problem === undefined ? undefined : ids.customError
                  }
                  onChange={(event) =>
                    setCustom({ ...custom, to: event.target.value })
                  }
                  className="h-10"
                />
              </Field>
            </div>
          )}
          {problem === undefined ? (
            <p className="text-[13px] text-muted-foreground">
              {formatPeriod(days.from, days.to, language)}
            </p>
          ) : (
            <p
              id={ids.customError}
              role="alert"
              className="text-[13px] text-destructive"
            >
              {t(problem)}
            </p>
          )}
        </div>

        <Field className="gap-1.5">
          <FieldLabel htmlFor={ids.account}>
            {t('transactions.export.accounts')}
          </FieldLabel>
          <NativeSelect
            id={ids.account}
            value={accountId}
            onChange={(event) => setAccountId(event.target.value)}
            className="h-10 w-full"
          >
            <NativeSelectOption value="">
              {t('transactions.filters.allAccounts')}
            </NativeSelectOption>
            {active.map((account) => (
              <NativeSelectOption key={account.id} value={account.id}>
                {account.name}
              </NativeSelectOption>
            ))}
            {archived.length > 0 && (
              <NativeSelectOptGroup label={t('transactions.filters.archived')}>
                {archived.map((account) => (
                  <NativeSelectOption key={account.id} value={account.id}>
                    {account.name}
                  </NativeSelectOption>
                ))}
              </NativeSelectOptGroup>
            )}
          </NativeSelect>
        </Field>

        <div className="flex flex-col gap-1.5">
          <span id={ids.preview} className="font-medium">
            {t('transactions.export.preview')}
          </span>
          <div
            role="region"
            aria-labelledby={ids.preview}
            aria-busy={file.isFetching}
            className="overflow-x-auto rounded-[10px] border bg-muted/40 px-3.5 py-3"
          >
            {problem !== undefined ? null : file.isError ? (
              <LoadFailed onRetry={() => void file.refetch()}>
                {t('transactions.export.prepareFailed')}
              </LoadFailed>
            ) : file.data === undefined ? (
              <p role="status" className="text-[13px] text-muted-foreground">
                {t('transactions.export.preparing')}
              </p>
            ) : (
              <>
                {file.data.firstLines.map((line, index) => (
                  <div
                    // The lines of one file never move, and two may be equal.
                    key={index}
                    className={cn(
                      'font-mono text-xs leading-5 whitespace-pre',
                      index === 0 && 'text-muted-foreground',
                    )}
                  >
                    {line}
                  </div>
                ))}
                {file.data.firstLines.length <= 1 && (
                  <p className="mt-1 text-[13px] text-muted-foreground">
                    {t('transactions.export.noRows')}
                  </p>
                )}
              </>
            )}
          </div>
        </div>

        <p className="flex items-start gap-2 rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70">
          <Info aria-hidden className="mt-0.5 size-4 flex-none" />
          {t('transactions.export.transferNote')}
        </p>
        <p className="text-[13px] text-muted-foreground">
          {t('transactions.export.formatNote')}
        </p>
      </div>

      <div className="flex flex-wrap items-center justify-end gap-2 border-t px-6 py-4">
        <DialogClose asChild>
          <Button variant="outline" size="lg" className="h-10">
            {t('common.cancel')}
          </Button>
        </DialogClose>
        <Button
          size="lg"
          className="h-10"
          disabled={!ready}
          onClick={() => {
            if (file.data !== undefined) {
              saveFile(file.data.file, exportFileName(days))
              onDownloaded()
            }
          }}
        >
          <Download aria-hidden />
          {t('transactions.export.download')}
        </Button>
      </div>
    </>
  )
}
