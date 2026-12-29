import {
  type Dispatch,
  memo,
  type ReactNode,
  type SetStateAction,
  useCallback,
  useId,
  useMemo,
  useState,
} from 'react'
import { flushSync } from 'react-dom'
import { useTranslation } from 'react-i18next'
import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type { ImportChoice, ImportRow, StatementImport } from '@/api/imports'
import { ApiError } from '@/api/problem'
import { ArchivedSection } from '@/components/ArchivedSection'
import { Chip, Problem, StepTitle } from '@/components/imports/ImportParts'
import { Button } from '@/components/ui/button'
import { NativeSelect, NativeSelectOption } from '@/components/ui/native-select'
import { categoryName } from '@/lib/categories'
import { type Day, formatDay } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import {
  confirmedChoice,
  isReadable,
  type ReadableRow,
  type RowChanges,
  type RowChoice,
  startingChoice,
  statementAccounts,
} from '@/lib/imports'
import { formatTransactionAmount } from '@/lib/transactions'
import { cn } from '@/lib/utils'

/** How many rows are shown at a time: each has two lists of choices, and a file up to 5,000 rows. */
const PAGE = 50

/** Where a row's date, description, type, category and amount go on a wide screen. */
const wideColumns =
  'md:grid-cols-[1.25rem_6rem_minmax(0,1.3fr)_9.5rem_minmax(0,1fr)_6.5rem]'

/**
 * Every row of the statement before anything is recorded, as in the design canvas: what it will be
 * recorded as, for the person to correct, and the ones that look recorded already left out until
 * they say otherwise. Rows imported before cannot be chosen, so they are apart, closed.
 */
export function ReviewStep({
  statement,
  rows,
  accounts,
  categories,
  changes,
  footer,
  confirming,
  error,
  onChange,
  onBack,
  onConfirm,
}: {
  statement: StatementImport
  rows: ImportRow[]
  accounts: Account[]
  categories: Category[]
  /** What the person changed, kept by the page so that a look back at the columns does not lose it. */
  changes: RowChanges
  /** The button that discards the file, which the columns have too. */
  footer: ReactNode
  confirming: boolean
  /** Why the last try to confirm was refused. */
  error: unknown
  onChange: Dispatch<SetStateAction<RowChanges>>
  onBack: () => void
  onConfirm: (choices: ImportChoice[], rows: ReadableRow[]) => void
}) {
  const { t } = useTranslation()
  const [shown, setShown] = useState(PAGE)
  const [tried, setTried] = useState(false)
  const listId = useId()

  const reviewed = rows
    .filter(isReadable)
    .filter(({ state }) => state !== 'IMPORTED_BEFORE')
  const importedBefore = rows
    .filter(isReadable)
    .filter(({ state }) => state === 'IMPORTED_BEFORE')
  const unreadable = rows.filter((row) => !isReadable(row))
  const alike = reviewed.filter(({ state }) => state === 'LOOKS_RECORDED')

  const options = useOptions(statement.accountId, accounts, categories)
  const { choices: confirmed } = statement
  const starting = useMemo(
    () =>
      new Map(
        rows
          .filter(isReadable)
          .map((row) => [row.line, startingChoice(row, confirmed, categories)]),
      ),
    [rows, confirmed, categories],
  )
  const choiceOf = (row: ReadableRow) =>
    changes[row.line] ?? starting.get(row.line)!
  const change = useCallback(
    (line: number, choice: RowChoice) =>
      onChange((before) => ({ ...before, [line]: choice })),
    [onChange],
  )

  const included = reviewed.filter((row) => choiceOf(row).included)
  const toConfirm = () => {
    const choices = included.map((row) =>
      confirmedChoice(row.line, choiceOf(row), options.usable),
    )
    const missing = choices.indexOf(undefined)
    if (missing === -1) {
      onConfirm(choices as ImportChoice[], included)
      return
    }
    // Shown first, since the row may be past the ones on the page, and then given the focus.
    const row = included[missing]
    flushSync(() => {
      setTried(true)
      setShown((count) => Math.max(count, reviewed.indexOf(row) + 1))
    })
    document.getElementById(targetId(listId, row.line))?.focus()
  }

  return (
    <div className="flex flex-col gap-5">
      <StepTitle>{t('imports.review.title')}</StepTitle>
      {statement.failure !== undefined && (
        <Problem>
          {t('imports.review.failed', { line: statement.failure.line })}{' '}
          {/* The code a request to record that row alone would have been refused with. */}
          {apiErrorMessage(new ApiError(422, statement.failure), t)}
        </Problem>
      )}
      <div className="flex flex-wrap gap-2">
        <Chip>{t('imports.rows', { count: rows.length })}</Chip>
        <Chip tone="strong">
          {t('imports.review.toImport', { count: included.length })}
        </Chip>
        {importedBefore.length > 0 && (
          <Chip>
            {t('imports.review.importedBefore', {
              count: importedBefore.length,
            })}
          </Chip>
        )}
        {alike.length > 0 && (
          <Chip tone="warning">
            {t('imports.review.alike', { count: alike.length })}
          </Chip>
        )}
        {unreadable.length > 0 && (
          <Chip tone="warning">
            {t('imports.review.unreadable', { count: unreadable.length })}
          </Chip>
        )}
      </div>
      {reviewed.length === 0 ? (
        <p className="rounded-xl border border-dashed bg-card p-4 text-muted-foreground">
          {t('imports.review.nothing')}
        </p>
      ) : (
        <>
          <p className="max-w-3xl text-muted-foreground">
            {t('imports.review.lead')}
          </p>
          <section
            aria-label={t('imports.review.list')}
            className="overflow-hidden rounded-[14px] border bg-card"
          >
            {/* Column titles for sighted people on wide screens; each field has its own name. */}
            <div
              aria-hidden
              className={cn(
                'hidden gap-x-4 border-b px-4 py-2.5 text-xs font-medium text-muted-foreground md:grid',
                wideColumns,
              )}
            >
              <span />
              <span>{t('imports.review.columns.date')}</span>
              <span>{t('imports.review.columns.description')}</span>
              <span>{t('imports.review.columns.type')}</span>
              <span>{t('imports.review.columns.target')}</span>
              <span className="text-right">
                {t('imports.review.columns.amount')}
              </span>
            </div>
            <ul className="divide-y divide-border/60">
              {reviewed.slice(0, shown).map((row) => {
                const choice = choiceOf(row)
                return (
                  <ReviewRow
                    key={row.line}
                    row={row}
                    choice={choice}
                    options={options}
                    targetId={targetId(listId, row.line)}
                    invalid={
                      (tried || statement.failure !== undefined) &&
                      choice.included &&
                      confirmedChoice(row.line, choice, options.usable) ===
                        undefined
                    }
                    onChange={change}
                  />
                )
              })}
            </ul>
            <ShowMore
              shown={shown}
              count={reviewed.length}
              onMore={() => setShown(shown + PAGE)}
            />
          </section>
        </>
      )}
      {unreadable.length > 0 && <UnreadableRows rows={unreadable} />}
      {importedBefore.length > 0 && <ImportedBefore rows={importedBefore} />}
      {error !== null && <Problem>{apiErrorMessage(error, t)}</Problem>}
      <div className="flex flex-wrap items-center justify-between gap-2">
        {footer}
        <span className="flex flex-wrap gap-2">
          <Button
            variant="outline"
            size="lg"
            className="h-10 px-4"
            onClick={onBack}
          >
            {t('imports.back')}
          </Button>
          <Button
            size="lg"
            className="h-10 px-4"
            disabled={included.length === 0 || confirming}
            onClick={toConfirm}
          >
            {t('imports.review.import', { count: included.length })}
          </Button>
        </span>
      </div>
    </div>
  )
}

function targetId(listId: string, line: number) {
  return `${listId}-${line}`
}

/** What the rows can be recorded as. Made once: every row has the same lists of choices. */
function useOptions(
  accountId: string,
  accounts: Account[],
  categories: Category[],
) {
  const { t } = useTranslation()
  return useMemo(() => {
    const others = statementAccounts(accounts).filter(
      ({ id }) => id !== accountId,
    )
    const active = categories.filter(({ archived }) => !archived)
    const categoryOptions = (kind: Category['kind']) =>
      active
        .filter((category) => category.kind === kind)
        .map((category) => (
          <NativeSelectOption key={category.id} value={category.id}>
            {categoryName(category, t)}
          </NativeSelectOption>
        ))
    return {
      others,
      usable: new Set([...others, ...active].map(({ id }) => id)),
      EXPENSE: categoryOptions('EXPENSE'),
      INCOME: categoryOptions('INCOME'),
      transferTo: others.map(({ id, name }) => (
        <NativeSelectOption key={id} value={id}>
          {t('imports.review.to', { name })}
        </NativeSelectOption>
      )),
      transferFrom: others.map(({ id, name }) => (
        <NativeSelectOption key={id} value={id}>
          {t('imports.review.from', { name })}
        </NativeSelectOption>
      )),
    }
  }, [accountId, accounts, categories, t])
}

/**
 * A row to review: one line of columns on a wide screen; on a phone what it is, then its choices.
 * The same elements move, rather than being drawn twice.
 */
const ReviewRow = memo(function ReviewRow({
  row,
  choice,
  options,
  targetId,
  invalid,
  onChange,
}: {
  row: ReadableRow
  choice: RowChoice
  options: ReturnType<typeof useOptions>
  /** Of the category or account, to give it the focus when it is missing. */
  targetId: string
  invalid: boolean
  onChange: (line: number, choice: RowChoice) => void
}) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const noteId = useId()
  const { line, description, type } = row
  const { included, transfer } = choice
  const target = transfer ? choice.transferAccountId : choice.categoryId
  const set = (change: Partial<RowChoice>) =>
    onChange(line, { ...choice, ...change })

  return (
    <li
      className={cn(
        'grid grid-cols-[1.25rem_minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 px-4 py-3 md:gap-x-4 md:py-2.5',
        wideColumns,
        row.looksLike !== undefined && !included && 'bg-amber-500/10',
      )}
    >
      {/* Larger than the box itself, to be tapped. */}
      <label className="-m-2.5 grid cursor-pointer place-items-center p-2.5">
        <input
          type="checkbox"
          checked={included}
          aria-label={t('imports.review.include', { description })}
          aria-describedby={row.looksLike === undefined ? undefined : noteId}
          onChange={(event) => set({ included: event.target.checked })}
          className="size-4.5 cursor-pointer accent-primary outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
        />
      </label>
      <span className="text-muted-foreground max-md:col-start-2 max-md:row-start-2 max-md:text-[13px]">
        <RowDay day={row.occurredOn} />
      </span>
      <span className="font-medium wrap-anywhere max-md:col-start-2 max-md:row-start-1">
        {description}
      </span>
      <div className="flex gap-2 max-md:col-span-2 max-md:col-start-2 max-md:row-start-3 max-md:mt-1.5 md:contents">
        <NativeSelect
          className="w-full max-md:flex-1"
          aria-label={t('imports.review.typeOf', { description })}
          disabled={!included}
          value={transfer ? 'TRANSFER' : type}
          onChange={(event) =>
            set(
              event.target.value === 'TRANSFER'
                ? {
                    transfer: true,
                    // With one other account there is nothing to choose.
                    transferAccountId:
                      choice.transferAccountId ??
                      (options.others.length === 1
                        ? options.others[0].id
                        : undefined),
                  }
                : { transfer: false },
            )
          }
        >
          <NativeSelectOption value={type}>
            {t(`transactions.types.${type}`)}
          </NativeSelectOption>
          <NativeSelectOption
            value="TRANSFER"
            disabled={options.others.length === 0}
          >
            {t('transactions.types.TRANSFER')}
          </NativeSelectOption>
        </NativeSelect>
        <NativeSelect
          id={targetId}
          className="w-full max-md:flex-1"
          aria-label={t('imports.review.targetOf', { description })}
          aria-invalid={invalid}
          disabled={!included}
          value={
            target !== undefined && options.usable.has(target) ? target : ''
          }
          onChange={({ target: { value } }) =>
            set(transfer ? { transferAccountId: value } : { categoryId: value })
          }
        >
          <NativeSelectOption value="" disabled>
            {t(
              transfer
                ? 'transactions.form.pickAccount'
                : 'transactions.form.pickCategory',
            )}
          </NativeSelectOption>
          {transfer
            ? type === 'EXPENSE'
              ? options.transferTo
              : options.transferFrom
            : options[type]}
        </NativeSelect>
      </div>
      <Amount
        row={row}
        transfer={transfer}
        language={language}
        className="max-md:col-start-3 max-md:row-start-1"
      />
      {row.looksLike !== undefined && (
        <p
          id={noteId}
          className="col-span-2 col-start-2 text-[13px] text-taken-text md:col-span-4 md:col-start-3"
        >
          <LooksLike row={row} like={row.looksLike} language={language} />
        </p>
      )}
    </li>
  )
})

function RowDay({ day }: { day: Day }) {
  const { i18n } = useTranslation()
  return formatDay(day, i18n.resolvedLanguage ?? 'en', {
    day: 'numeric',
    month: 'short',
    year: '2-digit',
  })
}

function Amount({
  row,
  transfer = false,
  language,
  className,
}: {
  row: ReadableRow
  transfer?: boolean
  language: string
  className?: string
}) {
  return (
    <span
      className={cn(
        'text-right font-medium whitespace-nowrap tabular-nums',
        transfer
          ? 'text-muted-foreground'
          : row.type === 'INCOME' && 'text-income-text',
        className,
      )}
    >
      {/* With the sign it has in the statement, a transfer's too: it says which way the money went. */}
      {formatTransactionAmount(row, language)}
    </span>
  )
}

/** "Looks like Rent, −€650.00 on Sun, 1 Nov, recorded by its recurring rule." */
function LooksLike({
  row,
  like,
  language,
}: {
  row: ReadableRow
  like: NonNullable<ImportRow['looksLike']>
  language: string
}) {
  const { t } = useTranslation()
  return t(`imports.review.looksLike.${like.originKind ?? 'BY_HAND'}`, {
    description: like.description,
    amount: formatTransactionAmount(row, language),
    date: formatDay(like.occurredOn, language, {
      weekday: 'short',
      day: 'numeric',
      month: 'short',
    }),
  })
}

function UnreadableRows({ rows }: { rows: ImportRow[] }) {
  const { t } = useTranslation()
  const [shown, setShown] = useState(PAGE)
  const titleId = useId()
  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-2.5">
      <h3 id={titleId} className="font-semibold">
        {t('imports.unreadable.title')}
      </h3>
      <div className="overflow-hidden rounded-[14px] border bg-card">
        <ul className="divide-y divide-border/60">
          {rows.slice(0, shown).map(({ line, problem }) => (
            <li key={line} className="flex flex-wrap gap-x-2 px-4 py-2.5">
              <span className="font-medium">
                {t('imports.unreadable.row', { line })}
              </span>
              <span className="text-foreground/75">
                {problem !== undefined &&
                  t(`imports.unreadable.problems.${problem}`)}
              </span>
            </li>
          ))}
        </ul>
        <ShowMore
          shown={shown}
          count={rows.length}
          onMore={() => setShown(shown + PAGE)}
        />
      </div>
    </section>
  )
}

function ImportedBefore({ rows }: { rows: ReadableRow[] }) {
  const { t, i18n } = useTranslation()
  const [shown, setShown] = useState(PAGE)
  return (
    <ArchivedSection
      headingLevel={3}
      title={t('imports.review.importedBeforeTitle', { count: rows.length })}
    >
      <div className="overflow-hidden rounded-[14px] border bg-card">
        <ul className="divide-y divide-border/60">
          {rows.slice(0, shown).map((row) => (
            <li
              key={row.line}
              className="grid grid-cols-[6rem_minmax(0,1fr)_auto] gap-x-4 px-4 py-2.5 text-foreground/75"
            >
              <span className="text-muted-foreground">
                <RowDay day={row.occurredOn} />
              </span>
              <span className="wrap-anywhere">{row.description}</span>
              <Amount row={row} language={i18n.resolvedLanguage ?? 'en'} />
            </li>
          ))}
        </ul>
        <ShowMore
          shown={shown}
          count={rows.length}
          onMore={() => setShown(shown + PAGE)}
        />
      </div>
    </ArchivedSection>
  )
}

/** The end of a list too long to show at once. */
function ShowMore({
  shown,
  count,
  onMore,
}: {
  shown: number
  count: number
  onMore: () => void
}) {
  const { t } = useTranslation()
  if (shown >= count) {
    return null
  }
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-t bg-muted/40 px-4 py-3">
      <span className="text-[13px] text-muted-foreground">
        {t('imports.review.showing', { shown, count })}
      </span>
      <Button variant="outline" size="lg" onClick={onMore}>
        {t('imports.review.showMore')}
      </Button>
    </div>
  )
}
