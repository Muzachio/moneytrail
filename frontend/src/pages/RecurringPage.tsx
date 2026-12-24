import type { TFunction } from 'i18next'
import {
  ChevronRight,
  EllipsisVertical,
  Pause,
  Pencil,
  Play,
  Plus,
  Repeat,
  Square,
} from 'lucide-react'
import { createElement, useEffect, useId, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useLocation } from 'react-router'
import {
  type RecurringRule,
  type RecurringRuleUpdate,
  useRecurringRules,
  useUpdateRecurringRule,
} from '@/api/recurring'
import { LoadFailed, Loading } from '@/components/QueryState'
import { TransactionDialog } from '@/components/transactions/TransactionDialog'
import { TransactionTabs } from '@/components/transactions/TransactionTabs'
import { useLedgerNames } from '@/components/transactions/useLedgerNames'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { apiToday, formatDate, formatDay, formatWeekday } from '@/lib/dates'
import { returnFocus } from '@/lib/focus'
import { apiErrorMessage } from '@/lib/forms'
import { cadence, comingUp, longDay, ruleElementId } from '@/lib/recurring'
import { formatTransactionAmount } from '@/lib/transactions'
import { useWideScreen } from '@/lib/useWideScreen'
import { cn } from '@/lib/utils'

type Names = ReturnType<typeof useLedgerNames>

/** Opens the edit dialog for `rule`; `opener` gets the focus back when it closes. */
type EditRule = (rule: RecurringRule, opener: HTMLElement | null) => void

/**
 * The Recurring tab of the Transactions page, as in the design canvas' "Recurring" board: the
 * person's rules with their next day and state, what they record in the next 30 days, and a new
 * transaction that repeats.
 */
export function RecurringPage() {
  const { t } = useTranslation()
  const [adding, setAdding] = useState(false)
  const [addOpener, setAddOpener] = useState<HTMLElement | null>(null)
  // Kept once the dialog closes, so it does not change while it fades out.
  const [editing, setEditing] = useState<RecurringRule>()
  const [editOpen, setEditOpen] = useState(false)
  const [editOpener, setEditOpener] = useState<HTMLElement | null>(null)

  const add = (opener: HTMLElement) => {
    setAddOpener(opener)
    setAdding(true)
  }
  const edit: EditRule = (rule, opener) => {
    setEditOpener(opener)
    setEditing(rule)
    setEditOpen(true)
  }

  return (
    <div className="flex flex-col gap-5">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-heading text-[1.75rem] leading-tight font-semibold tracking-tight">
            {t('recurring.title')}
          </h1>
          <p className="mt-1 text-muted-foreground">
            {t('recurring.description')}
          </p>
        </div>
        <Button
          variant="outline"
          size="lg"
          className="h-10.5 rounded-[10px] bg-card px-3.5"
          onClick={(event) => add(event.currentTarget)}
        >
          <Plus aria-hidden />
          {t('recurring.new')}
        </Button>
      </div>
      <TransactionTabs current="recurring" />
      <Rules onAdd={add} onEdit={edit} />
      <TransactionDialog
        open={adding}
        onOpenChange={setAdding}
        returnFocusTo={addOpener}
        repeat="MONTHLY"
      />
      {editing !== undefined && (
        <TransactionDialog
          open={editOpen}
          onOpenChange={setEditOpen}
          editingRule={editing}
          returnFocusTo={editOpener}
        />
      )}
    </div>
  )
}

function Rules({
  onAdd,
  onEdit,
}: {
  onAdd: (opener: HTMLElement) => void
  onEdit: EditRule
}) {
  const { t } = useTranslation()
  const rules = useRecurringRules()
  const names = useLedgerNames()
  const location = useLocation()
  const titleId = useId()
  // A link to a rule (`#rule-<id>`) shows its row, the ended ones opened if it is one of them.
  const target = location.hash.slice(1)
  const [endedToggled, setEndedToggled] = useState<boolean>()
  const focusedFor = useRef<string>(undefined)
  const loaded = rules.data !== undefined && !names.isPending

  useEffect(() => {
    if (!loaded || target === '' || focusedFor.current === location.key) {
      return
    }
    const row = document.getElementById(target)
    if (row !== null) {
      focusedFor.current = location.key
      row.focus()
      row.scrollIntoView?.({ block: 'center' })
    }
  }, [loaded, target, location.key])

  if (rules.data === undefined || names.isPending || names.isError) {
    if (!rules.isError && !names.isError) {
      return <Loading>{t('recurring.loading')}</Loading>
    }
    return (
      <LoadFailed
        onRetry={() => {
          void rules.refetch()
          names.refetch()
        }}
      >
        {t('recurring.loadFailed')}
      </LoadFailed>
    )
  }

  const all = rules.data
  if (all.length === 0) {
    return <NothingYet onAdd={onAdd} />
  }
  const running = all.filter((rule) => rule.status !== 'ENDED')
  const ended = all.filter((rule) => rule.status === 'ENDED')
  const active = running.filter((rule) => rule.status === 'ACTIVE').length
  const paused = running.length - active
  const heading =
    running.length === 0
      ? t('recurring.nothingActive')
      : [
          t('recurring.active', { count: active }),
          ...(paused > 0 ? [t('recurring.paused', { count: paused })] : []),
        ].join(' · ')
  const endedOpen =
    endedToggled ?? ended.some((rule) => ruleElementId(rule.id) === target)

  return (
    <div className="flex flex-wrap items-start gap-6">
      <section
        aria-labelledby={titleId}
        className="flex min-w-0 flex-[999_1_35rem] flex-col gap-3"
      >
        <h2 id={titleId} className="text-[15px] font-semibold">
          {heading}
        </h2>
        {running.length > 0 && (
          <ul className="rounded-[14px] border bg-card px-3 py-1 sm:px-4">
            {running.map((rule) => (
              <RuleRow
                key={rule.id}
                rule={rule}
                names={names}
                highlighted={ruleElementId(rule.id) === target}
                onEdit={onEdit}
              />
            ))}
          </ul>
        )}
        {ended.length > 0 && (
          <>
            <Button
              variant="ghost"
              className="self-start px-2 text-foreground/70"
              aria-expanded={endedOpen}
              onClick={() => setEndedToggled(!endedOpen)}
            >
              <ChevronRight
                aria-hidden
                className={cn('transition-transform', endedOpen && 'rotate-90')}
              />
              {t('recurring.ended', { count: ended.length })}
            </Button>
            {endedOpen && (
              <ul className="rounded-[14px] border bg-card px-3 py-1 sm:px-4">
                {ended.map((rule) => (
                  <EndedRow
                    key={rule.id}
                    rule={rule}
                    names={names}
                    highlighted={ruleElementId(rule.id) === target}
                  />
                ))}
              </ul>
            )}
          </>
        )}
      </section>
      {active > 0 && <ComingUp rules={all} />}
    </div>
  )
}

/** "Every month on the 1st · Housing · Everyday checking", "… · Everyday checking → Savings". */
function scheduleLine(
  rule: RecurringRule,
  names: Names,
  language: string,
  t: TFunction,
) {
  const when = cadence(rule, language, t)
  if (rule.type === 'TRANSFER') {
    return t('recurring.scheduleTransfer', {
      cadence: when,
      from: names.accountName(rule.fromAccountId),
      to: names.accountName(rule.toAccountId),
    })
  }
  const labels = names.labels(rule)
  return t('recurring.schedule', {
    cadence: when,
    category: labels.category,
    account: labels.account,
  })
}

/** A highlighted row, the one a link to the rule points at. */
const highlight = 'bg-muted/70 -mx-3 px-3 rounded-[10px] sm:-mx-4 sm:px-4'

function RuleRow({
  rule,
  names,
  highlighted,
  onEdit,
}: {
  rule: RecurringRule
  names: Names
  highlighted: boolean
  onEdit: EditRule
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  // A key per change: pausing, then resuming, are two changes (useMoneyMutation).
  const update = useUpdateRecurringRule()
  // The menu's button, which the edit and end dialogs give the focus back to.
  const [menuButton, setMenuButton] = useState<HTMLButtonElement | null>(null)
  const [ending, setEnding] = useState(false)
  // A phone has no room for the next day beside the amount: it goes under the schedule.
  const wide = useWideScreen()
  const paused = rule.status === 'PAUSED'
  const next = (
    <span className="block text-[13px] whitespace-nowrap text-muted-foreground">
      {rule.nextOn === undefined
        ? t('recurring.notRunning')
        : t('recurring.next', {
            date: formatDay(rule.nextOn, language, {
              weekday: 'short',
              day: 'numeric',
              month: 'short',
            }),
          })}
    </span>
  )
  const change = (body: RecurringRuleUpdate, onSuccess?: () => void) =>
    update.mutate({ id: rule.id, update: body }, { onSuccess })

  return (
    <li
      id={ruleElementId(rule.id)}
      tabIndex={-1}
      className={cn(
        'border-b outline-none last:border-b-0',
        highlighted && highlight,
      )}
    >
      <div className="grid min-h-17 grid-cols-[2.5rem_minmax(0,1fr)_auto_2.5rem] items-center gap-x-3 py-2.5 sm:gap-x-3.5">
        <span className="grid size-10 place-items-center rounded-full bg-muted text-foreground/75">
          {createElement(names.labels(rule).icon, {
            'aria-hidden': true,
            className: 'size-4.5',
          })}
        </span>
        <span className="min-w-0">
          <span className="flex min-w-0 items-center gap-2">
            <span className="truncate font-medium">{rule.description}</span>
            {paused && (
              <Badge className="bg-amber-100 text-amber-900">
                {t('recurring.pausedBadge')}
              </Badge>
            )}
          </span>
          <span
            className={cn(
              'block text-[13px] text-muted-foreground',
              wide ? 'truncate' : 'wrap-anywhere',
            )}
          >
            {scheduleLine(rule, names, language, t)}
          </span>
          {!wide && next}
        </span>
        <span className="self-start pt-0.5 text-right sm:self-center sm:pt-0">
          <span
            className={cn(
              'block font-semibold whitespace-nowrap tabular-nums',
              rule.type === 'INCOME' && 'text-income-text',
              paused && 'text-muted-foreground',
            )}
          >
            {formatTransactionAmount(rule, language)}
          </span>
          {wide && next}
        </span>
        {/* Not modal: the edit dialog opens as the menu closes (RowMenu). */}
        <DropdownMenu modal={false}>
          <DropdownMenuTrigger asChild>
            <Button
              ref={setMenuButton}
              variant="ghost"
              size="icon-lg"
              aria-label={t('recurring.menu', { name: rule.description })}
              disabled={update.isPending}
              className="text-foreground/70"
            >
              <EllipsisVertical aria-hidden />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-48">
            <DropdownMenuItem onSelect={() => onEdit(rule, menuButton)}>
              <Pencil aria-hidden />
              {t('recurring.edit')}
            </DropdownMenuItem>
            <DropdownMenuItem onSelect={() => change({ paused: !paused })}>
              {paused ? <Play aria-hidden /> : <Pause aria-hidden />}
              {paused ? t('recurring.resume') : t('recurring.pause')}
            </DropdownMenuItem>
            <DropdownMenuItem
              variant="destructive"
              onSelect={() => setEnding(true)}
            >
              <Square aria-hidden />
              {t('recurring.end')}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
      {paused && (
        <PausedNote
          rule={rule}
          names={names}
          onChange={() => onEdit(rule, menuButton)}
          onResume={() => change({ paused: false })}
          resuming={update.isPending}
        />
      )}
      {update.isError && !ending && (
        <p role="alert" className="mb-3 text-[13px] text-destructive">
          {`${t('recurring.changeFailed')} ${apiErrorMessage(update.error, t)}`}
        </p>
      )}
      <ConfirmEnd
        rule={rule}
        open={ending}
        onOpenChange={(open) => {
          setEnding(open)
          if (!open) {
            update.reset()
          }
        }}
        pending={update.isPending}
        error={update.isError ? apiErrorMessage(update.error, t) : undefined}
        onEnd={(endsOn) => change({ endsOn }, () => setEnding(false))}
        returnFocusTo={menuButton}
      />
    </li>
  )
}

/**
 * Why a paused rule records nothing, as in the design canvas: the person paused it, or the app did
 * when an occurrence was refused, an account or a category archived since say, with what to change.
 */
function PausedNote({
  rule,
  names,
  onChange,
  onResume,
  resuming,
}: {
  rule: RecurringRule
  names: Names
  onChange: () => void
  onResume: () => void
  resuming: boolean
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const date =
    rule.pausedAt === undefined ? '' : formatDate(rule.pausedAt, language)
  const archivedAccount = [rule.accountId, rule.fromAccountId, rule.toAccountId]
    .map(names.account)
    .find((account) => account?.archived)
  const category = names.category(rule.categoryId)

  let text: string
  let action: { label: string; run: () => void }
  if (rule.pausedBecause === undefined) {
    text = t('recurring.pausedByYou', { date })
    action = { label: t('recurring.resume'), run: onResume }
  } else if (
    rule.pausedBecause === 'account_archived' &&
    archivedAccount !== undefined
  ) {
    text = t('recurring.pausedBecause.account_archived', {
      date,
      name: archivedAccount.name,
    })
    action = { label: t('recurring.chooseAccount'), run: onChange }
  } else if (
    rule.pausedBecause === 'category_archived' &&
    category?.archived === true
  ) {
    text = t('recurring.pausedBecause.category_archived', {
      date,
      name: names.categoryName(rule.categoryId),
    })
    action = { label: t('recurring.chooseCategory'), run: onChange }
  } else {
    text = t('recurring.pausedBecause.other', { date })
    action = { label: t('recurring.change'), run: onChange }
  }

  return (
    <div className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-[10px] bg-amber-50 px-3 py-2 text-[13px] text-amber-900 sm:-mt-1 sm:ml-13.5">
      <span className="min-w-0 flex-[1_1_14rem]">{text}</span>
      <button
        type="button"
        disabled={resuming}
        onClick={action.run}
        className="rounded-sm font-semibold underline-offset-4 outline-none hover:underline focus-visible:ring-3 focus-visible:ring-ring/50 disabled:opacity-50"
      >
        {action.label}
      </button>
    </div>
  )
}

/**
 * Ending a rule makes today its last day, the earliest the API takes: it records nothing after it.
 * A rule that has not started yet ends on its first day, the earliest it can, so it says so.
 */
function ConfirmEnd({
  rule,
  open,
  onOpenChange,
  pending,
  error,
  onEnd,
  returnFocusTo,
}: {
  rule: RecurringRule
  open: boolean
  onOpenChange: (open: boolean) => void
  pending: boolean
  error: string | undefined
  onEnd: (endsOn: string) => void
  returnFocusTo: HTMLElement | null
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const today = apiToday()
  const notStarted = rule.startsOn > today
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        className="gap-5 p-6 sm:max-w-105"
        onCloseAutoFocus={(event) => returnFocus(event, returnFocusTo)}
      >
        <DialogHeader>
          <DialogTitle className="text-lg font-semibold">
            {t('recurring.confirmEnd.title', { name: rule.description })}
          </DialogTitle>
          <DialogDescription>
            {notStarted
              ? t('recurring.confirmEnd.notStarted', {
                  date: longDay(rule.startsOn, language),
                })
              : t('recurring.confirmEnd.description')}
          </DialogDescription>
        </DialogHeader>
        {error !== undefined && (
          <p
            role="alert"
            className="rounded-lg bg-destructive/10 px-3 py-2.5 text-sm text-destructive"
          >
            {error}
          </p>
        )}
        <DialogFooter className="mx-0 mb-0 border-0 bg-transparent p-0">
          <DialogClose asChild>
            <Button variant="outline" size="lg" className="h-10">
              {t('recurring.confirmEnd.keep')}
            </Button>
          </DialogClose>
          <Button
            variant="destructive"
            size="lg"
            className="h-10"
            disabled={pending}
            onClick={() => onEnd(notStarted ? rule.startsOn : today)}
          >
            {t('recurring.confirmEnd.end')}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function EndedRow({
  rule,
  names,
  highlighted,
}: {
  rule: RecurringRule
  names: Names
  highlighted: boolean
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const ended =
    rule.endsOn === undefined
      ? undefined
      : t('recurring.endedOn', {
          date: formatDay(rule.endsOn, language, {
            day: 'numeric',
            month: 'long',
            year: 'numeric',
          }),
        })
  return (
    <li
      id={ruleElementId(rule.id)}
      tabIndex={-1}
      className={cn(
        'grid grid-cols-[2.5rem_minmax(0,1fr)_auto] items-center gap-x-3 border-b py-3 outline-none last:border-b-0 sm:gap-x-3.5',
        highlighted && highlight,
      )}
    >
      <span className="grid size-10 place-items-center rounded-full bg-muted text-muted-foreground">
        {createElement(names.labels(rule).icon, {
          'aria-hidden': true,
          className: 'size-4.5',
        })}
      </span>
      <span className="min-w-0">
        <span className="block truncate font-medium text-foreground/70">
          {rule.description}
        </span>
        <span className="block text-[13px] text-muted-foreground">
          {[scheduleLine(rule, names, language, t), ended]
            .filter(Boolean)
            .join(' · ')}
        </span>
      </span>
      <span className="font-semibold text-muted-foreground tabular-nums">
        {formatTransactionAmount(rule, language)}
      </span>
    </li>
  )
}

/** What the active rules record in the next 30 days, by day, as in the design canvas. */
function ComingUp({ rules }: { rules: RecurringRule[] }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  const upcoming = comingUp(rules, apiToday())
  return (
    <aside
      aria-labelledby={titleId}
      className="flex min-w-0 flex-[1_1_20rem] flex-col gap-3 rounded-[14px] border bg-card px-5 py-4.5"
    >
      <div>
        <h2 id={titleId} className="text-[15px] font-semibold">
          {t('recurring.comingUp.title')}
        </h2>
        <p className="mt-0.5 text-[13px] text-muted-foreground">
          {t('recurring.comingUp.period')}
        </p>
      </div>
      {upcoming.length === 0 ? (
        <p className="text-muted-foreground">{t('recurring.comingUp.none')}</p>
      ) : (
        <ol className="flex flex-col">
          {upcoming.map(({ day, rule }) => {
            const weekday = formatWeekday(day, language)
            return (
              <li
                key={`${rule.id} ${day}`}
                className="grid grid-cols-[2.75rem_minmax(0,1fr)_auto] items-center gap-x-3 border-b py-2.5 last:border-b-0"
              >
                <span className="flex flex-col items-center rounded-[10px] bg-muted py-1">
                  <span className="text-[11px] font-medium tracking-wide text-muted-foreground uppercase">
                    {formatDay(day, language, { month: 'short' })}
                  </span>
                  <span className="text-[17px] leading-tight font-semibold tabular-nums">
                    {Number(day.slice(8))}
                  </span>
                </span>
                <span className="min-w-0">
                  <span className="block truncate font-medium">
                    {rule.description}
                  </span>
                  <span className="block text-xs text-muted-foreground">
                    {rule.type === 'TRANSFER'
                      ? t('recurring.comingUp.transfer', { weekday })
                      : weekday}
                  </span>
                </span>
                <span
                  className={cn(
                    'font-medium whitespace-nowrap tabular-nums',
                    rule.type === 'INCOME' && 'text-income-text',
                  )}
                >
                  {formatTransactionAmount(rule, language)}
                </span>
              </li>
            )
          })}
        </ol>
      )}
      <p className="rounded-[10px] bg-muted px-3 py-2.5 text-[13px] text-foreground/70">
        {t('recurring.comingUp.note')}
      </p>
    </aside>
  )
}

function NothingYet({ onAdd }: { onAdd: (opener: HTMLElement) => void }) {
  const { t } = useTranslation()
  return (
    <section className="flex flex-col items-center gap-1.5 rounded-[14px] border border-dashed bg-card px-6 py-14 text-center">
      <span className="grid size-12 place-items-center rounded-full bg-muted text-foreground/70">
        <Repeat aria-hidden className="size-5.5" />
      </span>
      <h2 className="mt-2.5 text-lg font-semibold">
        {t('recurring.empty.title')}
      </h2>
      <p className="max-w-md text-muted-foreground">
        {t('recurring.empty.description')}
      </p>
      <Button
        size="lg"
        className="mt-3.5 h-10 px-4"
        onClick={(event) => onAdd(event.currentTarget)}
      >
        <Plus aria-hidden />
        {t('recurring.new')}
      </Button>
    </section>
  )
}
