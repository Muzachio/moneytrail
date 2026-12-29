import { FileText } from 'lucide-react'
import { type ReactNode, useId, useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  type ImportDateFormat,
  type ImportDecimalSeparator,
  type ImportedFile,
  type ImportRow,
  type ImportSign,
  type StatementImport,
  useMapImport,
} from '@/api/imports'
import { Problem, StepTitle } from '@/components/imports/ImportParts'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import { NativeSelect, NativeSelectOption } from '@/components/ui/native-select'
import { formatDay } from '@/lib/dates'
import { apiErrorMessage } from '@/lib/forms'
import {
  choicesOf,
  type ColumnChoices,
  type ColumnRole,
  columnRoles,
  isReadable,
  mappingOf,
  roleOf,
  withRole,
} from '@/lib/imports'
import { formatTransactionAmount } from '@/lib/transactions'
import { cn } from '@/lib/utils'

const dateFormats: ImportDateFormat[] = [
  'DAY_MONTH_YEAR',
  'MONTH_DAY_YEAR',
  'YEAR_MONTH_DAY',
]
const decimalSeparators: ImportDecimalSeparator[] = ['COMMA', 'POINT']
const signs: ImportSign[] = ['MINUS', 'PLUS']

/** How many rows are shown as they will be read. */
const PREVIEW_ROWS = 5

/**
 * What each column of the file holds, as in the design canvas. As soon as the date, the description
 * and the amount have theirs, the mapping is sent, and the rows shown below are the API's own
 * reading of the file, never a second one made here.
 */
export function ColumnsStep({
  statement,
  file,
  fileName,
  footer,
  onRemap,
  onChooseAnother,
  onContinue,
}: {
  statement: StatementImport
  file: ImportedFile
  fileName: string | undefined
  /** The button that discards the file, which the review has too. */
  footer: ReactNode
  /** The rows are about to be read another way. */
  onRemap: () => void
  onChooseAnother: () => void
  onContinue: () => void
}) {
  const { t } = useTranslation()
  const map = useMapImport(statement.id)
  const [choices, setChoices] = useState(() => choicesOf(statement.mapping))
  const mapping = mappingOf(choices)

  const change = (next: ColumnChoices) => {
    setChoices(next)
    const complete = mappingOf(next)
    if (complete !== undefined) {
      onRemap()
      map.mutate(complete)
    }
  }

  return (
    <div className="flex flex-col gap-5">
      <StepTitle>{t('imports.columns.title')}</StepTitle>
      <FileCard
        file={file}
        fileName={fileName}
        onChooseAnother={onChooseAnother}
      />
      <p className="text-muted-foreground">{t('imports.columns.lead')}</p>
      <FirstRows
        file={file}
        choices={choices}
        onChoose={(column, role) => change(withRole(choices, column, role))}
      />
      <Formats
        choices={choices}
        // What the API guessed, until the person says otherwise.
        read={mapping === undefined ? undefined : statement.mapping}
        onChange={change}
      />
      {map.isError && (
        <Problem>
          {t('imports.columns.failed')} {apiErrorMessage(map.error, t)}
        </Problem>
      )}
      {mapping === undefined || statement.rows === undefined ? (
        <p className="rounded-xl border border-dashed bg-card p-4 text-muted-foreground">
          {t('imports.columns.incomplete')}
        </p>
      ) : (
        <Preview rows={statement.rows} busy={map.isPending} />
      )}
      <div className="flex flex-wrap items-center justify-between gap-2">
        {footer}
        {map.isError && mapping !== undefined ? (
          <Button
            size="lg"
            className="h-10 px-4"
            onClick={() => map.mutate(mapping)}
          >
            {t('common.tryAgain')}
          </Button>
        ) : (
          <Button
            size="lg"
            className="h-10 px-4"
            disabled={
              mapping === undefined ||
              statement.rows === undefined ||
              map.isPending
            }
            onClick={onContinue}
          >
            {t('imports.continue')}
          </Button>
        )}
      </div>
    </div>
  )
}

/** The file as it was read. Its name is only known on the device that picked it. */
function FileCard({
  file,
  fileName,
  onChooseAnother,
}: {
  file: ImportedFile
  fileName: string | undefined
  onChooseAnother: () => void
}) {
  const { t } = useTranslation()
  return (
    <div className="flex flex-wrap items-center gap-3 rounded-xl border bg-card px-4 py-3">
      <span className="grid size-9 flex-none place-items-center rounded-[10px] bg-muted text-foreground/80">
        <FileText aria-hidden className="size-4.5" />
      </span>
      <span className="min-w-0 flex-1 basis-40">
        <span className="block font-medium wrap-anywhere">
          {fileName ?? t('imports.columns.file')}
        </span>
        <span className="block text-[13px] text-muted-foreground">
          {t('imports.columns.readAs', {
            rows: t('imports.rows', { count: file.rowCount }),
            separator: t(`imports.separators.${file.separator}`),
            encoding: t(`imports.encodings.${file.encoding}`),
          })}
        </span>
      </span>
      <Button variant="outline" size="lg" onClick={onChooseAnother}>
        {t('imports.chooseAnother')}
      </Button>
    </div>
  )
}

/** The file's first rows as they are, each column under what the person says it holds. */
function FirstRows({
  file,
  choices,
  onChoose,
}: {
  file: ImportedFile
  choices: ColumnChoices
  onChoose: (column: number, role: ColumnRole | undefined) => void
}) {
  const { t } = useTranslation()
  const columns = file.columns.map((name, column) => ({
    // Two columns may have the same name, and one may have none.
    name: name.trim() || t('imports.columns.unnamed', { number: column + 1 }),
    role: roleOf(choices, column),
  }))
  return (
    <div
      role="region"
      aria-label={t('imports.columns.firstRows')}
      tabIndex={0}
      className="overflow-x-auto rounded-[14px] border bg-card outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
    >
      <table className="w-full border-collapse text-left text-[13px]">
        <thead>
          <tr className="border-b align-bottom">
            {columns.map(({ name, role }, column) => (
              <th key={column} scope="col" className="min-w-38 p-3 font-medium">
                <span className="mb-1.5 block">{name}</span>
                <NativeSelect
                  className="w-full"
                  aria-label={t('imports.columns.holds', { name })}
                  value={role ?? ''}
                  onChange={({ target }) =>
                    onChoose(
                      column,
                      columnRoles.find((one) => one === target.value),
                    )
                  }
                >
                  <NativeSelectOption value="">
                    {t('imports.columns.ignore')}
                  </NativeSelectOption>
                  {columnRoles.map((one) => (
                    <NativeSelectOption key={one} value={one}>
                      {t(`imports.columns.roles.${one}`)}
                    </NativeSelectOption>
                  ))}
                </NativeSelect>
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border/60 font-mono">
          {file.firstRows.map((cells, row) => (
            <tr key={row}>
              {columns.map(({ role }, column) => (
                <td
                  key={column}
                  className={cn(
                    'max-w-72 truncate px-3 py-2 whitespace-nowrap',
                    role === undefined && 'text-muted-foreground',
                  )}
                >
                  {cells[column]?.trim() || '·'}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** How dates and amounts are written: guessed by the API, and for the person to correct. */
function Formats({
  choices,
  read,
  onChange,
}: {
  choices: ColumnChoices
  read: StatementImport['mapping']
  onChange: (choices: ColumnChoices) => void
}) {
  const { t } = useTranslation()
  if (read === undefined) {
    return null
  }
  return (
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
      <Choice
        label={t('imports.columns.dates')}
        options={dateFormats}
        value={choices.dateFormat ?? read.dateFormat}
        text={(format) => t(`imports.dateFormats.${format}`)}
        onChange={(dateFormat) => onChange({ ...choices, dateFormat })}
      />
      <Choice
        label={t('imports.columns.amounts')}
        options={decimalSeparators}
        value={choices.decimalSeparator ?? read.decimalSeparator}
        text={(mark) => t(`imports.decimalSeparators.${mark}`)}
        onChange={(decimalSeparator) =>
          onChange({ ...choices, decimalSeparator })
        }
      />
      {choices.columns.amount !== undefined && (
        <Choice
          label={t('imports.columns.moneyOut')}
          options={signs}
          value={choices.moneyOut}
          text={(sign) => t(`imports.signs.${sign}`)}
          onChange={(moneyOut) => onChange({ ...choices, moneyOut })}
        />
      )}
    </div>
  )
}

function Choice<T extends string>({
  label,
  options,
  value,
  text,
  onChange,
}: {
  label: string
  options: T[]
  value: T | undefined
  text: (option: T) => string
  onChange: (option: T) => void
}) {
  const id = useId()
  return (
    <div className="flex flex-col gap-2">
      <Label htmlFor={id}>{label}</Label>
      <NativeSelect
        id={id}
        className="w-full"
        value={value}
        onChange={({ target }) => {
          const chosen = options.find((option) => option === target.value)
          if (chosen !== undefined) {
            onChange(chosen)
          }
        }}
      >
        {options.map((option) => (
          <NativeSelectOption key={option} value={option}>
            {text(option)}
          </NativeSelectOption>
        ))}
      </NativeSelect>
    </div>
  )
}

function Preview({ rows, busy }: { rows: ImportRow[]; busy: boolean }) {
  const { t, i18n } = useTranslation()
  const language = i18n.resolvedLanguage ?? 'en'
  const titleId = useId()
  const unreadable = rows.filter((row) => !isReadable(row)).length
  return (
    <section
      aria-labelledby={titleId}
      aria-busy={busy}
      className={cn(
        'flex flex-col gap-2.5 transition-opacity',
        busy && 'opacity-60',
      )}
    >
      <h3 id={titleId} className="font-semibold">
        {t('imports.columns.preview')}
      </h3>
      <ul className="divide-y divide-border/60 rounded-[14px] border bg-card">
        {rows.slice(0, PREVIEW_ROWS).map((row) => (
          <li
            key={row.line}
            className="grid grid-cols-[minmax(0,1fr)_auto] items-baseline gap-x-4 px-4 py-2.5 sm:grid-cols-[11rem_minmax(0,1fr)_auto]"
          >
            {isReadable(row) ? (
              <>
                <span className="text-muted-foreground max-sm:col-start-1 max-sm:row-start-2 max-sm:text-[13px]">
                  {formatDay(row.occurredOn, language, {
                    weekday: 'short',
                    day: 'numeric',
                    month: 'short',
                    year: 'numeric',
                  })}
                </span>
                <span className="font-medium wrap-anywhere">
                  {row.description}
                </span>
                <span
                  className={cn(
                    'text-right font-medium whitespace-nowrap tabular-nums',
                    row.type === 'INCOME' && 'text-income-text',
                  )}
                >
                  {formatTransactionAmount(row, language)}
                </span>
              </>
            ) : (
              <span className="col-span-full text-taken-text">
                {t('imports.unreadable.row', { line: row.line })}{' '}
                {row.problem !== undefined &&
                  t(`imports.unreadable.problems.${row.problem}`)}
              </span>
            )}
          </li>
        ))}
      </ul>
      {unreadable > 0 && (
        <p className="text-[13px] text-taken-text">
          {t('imports.columns.unreadable', {
            count: unreadable,
            rows: t('imports.rows', { count: rows.length }),
          })}
        </p>
      )}
    </section>
  )
}
