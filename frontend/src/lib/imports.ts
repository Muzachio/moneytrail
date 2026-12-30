import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type {
  ImportChoice,
  ImportDateFormat,
  ImportDecimalSeparator,
  ImportMapping,
  ImportRow,
  ImportSign,
  StatementImport,
} from '@/api/imports'
import { type Month, monthOf } from '@/lib/dates'

/** The largest file the API reads (`StatementCsv` in the spec), so a bigger one is not even sent. */
export const MAX_STATEMENT_BYTES = 1_048_576

/** The accounts a statement can go into, and a transfer can go to: a group's only has its shares. */
export function statementAccounts(accounts: readonly Account[]) {
  return accounts.filter(
    (account) => !account.archived && account.type !== 'GROUP',
  )
}

/** Where a statement is imported into an account, or an import of it once uploaded. */
export function importPath(accountId: string, importId?: string) {
  const path = `/accounts/${accountId}/import`
  return importId === undefined ? path : `${path}/${importId}`
}

/** What a page of the import keeps in the browser's history, which the API does not know. */
export type ImportPageState = {
  /** The picked file's name. It is never sent, so after opening the import elsewhere it is unknown. */
  fileName?: string
  /** The month of the latest transaction confirmed, where the link to the transactions goes. */
  month?: Month
} | null

/** What a column can hold, in the order the choices are offered; any other column is ignored. */
export const columnRoles = [
  'date',
  'description',
  'amount',
  'debit',
  'credit',
  'category',
] as const

export type ColumnRole = (typeof columnRoles)[number]

/** What the person has said so far about the columns: complete or not, unlike an `ImportMapping`. */
export type ColumnChoices = {
  /** The place of the column that holds each thing. */
  columns: Partial<Record<ColumnRole, number>>
  /** Of a single amount column, which amounts are money out. */
  moneyOut: ImportSign
  /** Left out until the person chooses: the API then guesses them from the cells. */
  dateFormat?: ImportDateFormat
  decimalSeparator?: ImportDecimalSeparator
}

export function choicesOf(mapping: ImportMapping | undefined): ColumnChoices {
  if (mapping === undefined) {
    return { columns: {}, moneyOut: 'MINUS' }
  }
  return {
    columns: {
      date: mapping.dateColumn,
      description: mapping.descriptionColumn,
      amount: mapping.amountColumn,
      debit: mapping.debitColumn,
      credit: mapping.creditColumn,
      category: mapping.categoryColumn,
    },
    moneyOut: mapping.moneyOut ?? 'MINUS',
    dateFormat: mapping.dateFormat,
    decimalSeparator: mapping.decimalSeparator,
  }
}

export function roleOf(choices: ColumnChoices, column: number) {
  return columnRoles.find((role) => choices.columns[role] === column)
}

/**
 * `choices` with `column` holding `role`, or nothing. A column holds one thing and a thing is in one
 * column, and the amount is in one column or in two. A format chosen for another column says nothing
 * about this one, so it is guessed again.
 */
export function withRole(
  choices: ColumnChoices,
  column: number,
  role: ColumnRole | undefined,
): ColumnChoices {
  const before = roleOf(choices, column)
  const columns = { ...choices.columns }
  if (before !== undefined) {
    delete columns[before]
  }
  if (role !== undefined) {
    columns[role] = column
  }
  if (role === 'amount') {
    delete columns.debit
    delete columns.credit
  } else if (role === 'debit' || role === 'credit') {
    delete columns.amount
  }
  const changed = [before, role]
  const amountChanged = changed.some(
    (one) => one === 'amount' || one === 'debit' || one === 'credit',
  )
  return {
    ...choices,
    columns,
    ...(changed.includes('date') && { dateFormat: undefined }),
    ...(amountChanged && { decimalSeparator: undefined }),
  }
}

/** The mapping to send, once the date, the description and the amount have their columns. */
export function mappingOf({
  columns: { date, description, amount, debit, credit, category },
  moneyOut,
  dateFormat,
  decimalSeparator,
}: ColumnChoices): ImportMapping | undefined {
  const money =
    amount !== undefined
      ? { amountColumn: amount, moneyOut }
      : debit !== undefined && credit !== undefined
        ? { debitColumn: debit, creditColumn: credit }
        : undefined
  if (date === undefined || description === undefined || money === undefined) {
    return undefined
  }
  return {
    dateColumn: date,
    descriptionColumn: description,
    ...money,
    ...(category !== undefined && { categoryColumn: category }),
    ...(dateFormat !== undefined && { dateFormat }),
    ...(decimalSeparator !== undefined && { decimalSeparator }),
  }
}

/** A row that can be recorded: the API leaves what it holds out only when it cannot be read. */
export type ReadableRow = ImportRow &
  Required<
    Pick<ImportRow, 'occurredOn' | 'description' | 'type' | 'amount'>
  > & { type: 'EXPENSE' | 'INCOME' }

export function isReadable(row: ImportRow): row is ReadableRow {
  return row.state !== 'UNREADABLE'
}

/** What the person decided about a row. The category stays while it is a transfer, to come back to. */
export type RowChoice = {
  included: boolean
  transfer: boolean
  categoryId?: string
  transferAccountId?: string
}

/** What the person changed in the review, by the row's line in the file. */
export type RowChanges = Record<number, RowChoice>

/**
 * What the review starts from: what the person had confirmed when that failed, else every row but
 * those that look recorded already, each with its suggested category or else Other.
 */
export function startingChoice(
  row: ReadableRow,
  confirmed: StatementImport['choices'],
  categories: readonly Category[],
): RowChoice {
  const chosen = confirmed?.find(({ line }) => line === row.line)
  return {
    included:
      confirmed === undefined ? row.state === 'NEW' : chosen !== undefined,
    transfer: chosen?.transferAccountId !== undefined,
    categoryId:
      chosen?.categoryId ??
      row.categoryId ??
      otherCategory(row.type, categories)?.id,
    transferAccountId: chosen?.transferAccountId,
  }
}

/**
 * The ledger's own Other, whatever the person calls it now: the only default category with the plain
 * tag, an icon that no default category ever changes. None when it is archived.
 */
function otherCategory(
  type: ReadableRow['type'],
  categories: readonly Category[],
) {
  return categories.find(
    (category) =>
      category.default &&
      category.icon === 'tag' &&
      category.kind === type &&
      !category.archived,
  )
}

/**
 * What to send for a row, or `undefined` while its category or account is missing. One archived
 * since it was chosen is not in `usable` any more, so it is missing too.
 */
export function confirmedChoice(
  line: number,
  { transfer, categoryId, transferAccountId }: RowChoice,
  usable: ReadonlySet<string>,
): ImportChoice | undefined {
  const id = transfer ? transferAccountId : categoryId
  if (id === undefined || !usable.has(id)) {
    return undefined
  }
  return transfer ? { line, transferAccountId: id } : { line, categoryId: id }
}

/** The month of the latest of `rows`, which has at least one of them. */
export function latestMonth(rows: readonly ReadableRow[]): Month | undefined {
  const latest = rows
    .map(({ occurredOn }) => occurredOn)
    .sort()
    .at(-1)
  return latest === undefined ? undefined : monthOf(latest)
}
