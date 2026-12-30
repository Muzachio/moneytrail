import type {
  ImportDateFormat,
  ImportDecimalSeparator,
  ImportedFile,
  ImportMapping,
  ImportRow,
} from '@/api/imports'
import { type Day, isDay } from '@/lib/dates'
import { Refused } from './fakeTransactions'

type CsvRecord = { line: number; cells: string[] }

/** A statement read from its bytes: what the columns are called, and the rows under them. */
export type Statement = {
  file: ImportedFile
  rows: CsvRecord[]
}

/** A row as its mapping reads it: `cents` below zero for money out. */
export type ReadRow =
  | {
      line: number
      occurredOn: Day
      description: string
      cents: number
      category: string
    }
  | { line: number; problem: NonNullable<ImportRow['problem']> }

const separators = { SEMICOLON: ';', TAB: '\t', COMMA: ',' } as const

const MAX_ROWS = 5000

/**
 * A bank's CSV read as the API reads it (ADR-0021), for the demo, where the file never leaves the
 * device: the encoding, the separator and the line with the column names come from the bytes. The
 * API reads more kinds of files than this one.
 */
export function readStatement(bytes: Uint8Array): Statement {
  const { encoding, text } = decode(bytes)
  const table = split(text)
  if (table === undefined || text.includes('\0')) {
    throw new Refused(422, 'import_file_unreadable')
  }
  // The column names are the fullest line above the first transaction: a bank may write others there.
  const first = table.records.findIndex(({ cells }) => looksLikeARow(cells))
  const above = table.records.slice(0, first === -1 ? undefined : first)
  const header = above.reduce<CsvRecord | undefined>(
    (fullest, found) =>
      filled(found) > (fullest === undefined ? 1 : filled(fullest))
        ? found
        : fullest,
    undefined,
  )
  if (header === undefined) {
    throw new Refused(422, 'import_header_missing')
  }
  const rows = table.records.slice(table.records.indexOf(header) + 1)
  if (rows.length === 0) {
    throw new Refused(422, 'import_file_empty')
  }
  if (rows.length > MAX_ROWS) {
    throw new Refused(422, 'import_too_many_rows')
  }
  return {
    file: {
      encoding,
      separator: table.separator,
      columns: header.cells,
      rowCount: rows.length,
      firstRows: rows.slice(0, 5).map(({ cells }) => cells),
    },
    rows,
  }
}

/** UTF-8, which text with accents in Windows-1252 almost never is, else Windows-1252. */
function decode(bytes: Uint8Array): Pick<ImportedFile, 'encoding'> & {
  text: string
} {
  try {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
    return { encoding: 'UTF_8', text }
  } catch {
    const text = new TextDecoder('windows-1252').decode(bytes)
    return { encoding: 'WINDOWS_1252', text }
  }
}

/** The separator that gives the most cells in lines as wide as each other. */
function split(text: string) {
  let best:
    | {
        separator: ImportedFile['separator']
        records: CsvRecord[]
        cells: number
      }
    | undefined
  for (const [name, separator] of Object.entries(separators)) {
    const records = recordsOf(text, separator)
    const cellsByWidth = new Map<number, number>()
    for (const { cells } of records) {
      const width = cells.length
      cellsByWidth.set(width, (cellsByWidth.get(width) ?? 0) + width)
    }
    cellsByWidth.delete(1)
    const cells = Math.max(0, ...cellsByWidth.values())
    if (cells > (best?.cells ?? 0)) {
      best = {
        separator: name as ImportedFile['separator'],
        records,
        cells,
      }
    }
  }
  return best
}

/** The lines with something in them. A quoted cell may hold the separator, or a line break. */
function recordsOf(text: string, separator: string): CsvRecord[] {
  const records: CsvRecord[] = []
  let record: CsvRecord = { line: 1, cells: [] }
  let line = 1
  let cell = ''
  let quoted = false
  const endRecord = () => {
    record.cells.push(cell)
    if (record.cells.some((found) => found.trim() !== '')) {
      records.push(record)
    }
    cell = ''
    record = { line: line + 1, cells: [] }
  }
  for (let at = 0; at < text.length; at++) {
    const character = text[at]
    if (character === '"' && (quoted || cell === '')) {
      if (quoted && text[at + 1] === '"') {
        cell += '"'
        at++
      } else {
        quoted = !quoted
      }
    } else if (!quoted && character === separator) {
      record.cells.push(cell)
      cell = ''
    } else if (!quoted && character === '\n') {
      endRecord()
      line++
    } else if (quoted || character !== '\r') {
      cell += character
      if (character === '\n') {
        line++
      }
    }
  }
  endRecord()
  return records
}

function filled({ cells }: CsvRecord) {
  return cells.filter((cell) => cell.trim() !== '').length
}

const dateFormats = [
  'DAY_MONTH_YEAR',
  'MONTH_DAY_YEAR',
  'YEAR_MONTH_DAY',
] as const
const decimalSeparators = ['COMMA', 'POINT'] as const

function looksLikeARow(cells: string[]) {
  const isDate = (cell: string) =>
    dateFormats.some((format) => readDay(cell, format) !== undefined)
  return (
    cells.some(isDate) &&
    cells.some(
      (cell) =>
        !isDate(cell) &&
        decimalSeparators.some((mark) => readCents(cell, mark) !== undefined),
    )
  )
}

const YEAR_LAST = /^(\d{1,2})([-/.])(\d{1,2})\2(\d{4}|\d{2})(?:[ T].*)?$/
const YEAR_FIRST = /^(\d{4})([-/.]?)(\d{2})\2(\d{2})(?:[ T].*)?$/

function readDay(cell: string, format: ImportDateFormat): Day | undefined {
  const text = cell.trim()
  let parts: string[] | undefined
  if (format === 'YEAR_MONTH_DAY') {
    const [, year, , month, day] = YEAR_FIRST.exec(text) ?? []
    parts = [year, month, day]
  } else {
    const [, first, , second, year] = YEAR_LAST.exec(text) ?? []
    parts = [
      year?.length === 2 ? `20${year}` : year,
      ...(format === 'DAY_MONTH_YEAR' ? [second, first] : [first, second]),
    ]
  }
  const day = parts.map((part) => part?.padStart(2, '0')).join('-')
  return isDay(day) ? day : undefined
}

// Digits, in threes or not split at all, and at most two decimals.
const amounts: Record<ImportDecimalSeparator, RegExp> = {
  COMMA: /^(\d{1,3}(?:[.'\s]\d{3})+|\d+)(?:,(\d{1,2}))?$/,
  POINT: /^(\d{1,3}(?:[,'\s]\d{3})+|\d+)(?:\.(\d{1,2}))?$/,
}

/** An amount as whole cents, read from its digits: never through a float. */
function readCents(cell: string, decimal: ImportDecimalSeparator) {
  const text = cell.replace(/€|EUR/i, '').trim()
  const minus = /^[-\u2212]|[-\u2212]$/.test(text)
  const match = amounts[decimal].exec(
    text.replace(/^[-+\u2212]\s*|\s*[-+\u2212]$/, ''),
  )
  if (match === null) {
    return undefined
  }
  const [, units, decimals = ''] = match
  const cents = Number(units.replace(/\D/g, '') + decimals.padEnd(2, '0'))
  return Number.isSafeInteger(cents) ? (minus ? -cents : cents) : undefined
}

/** The option that reads the most of `cells`, the first of them when that does not tell. */
function guess<T>(
  options: readonly T[],
  cells: string[],
  reads: (cell: string, option: T) => boolean,
): T {
  const count = (option: T) =>
    cells.filter((cell) => reads(cell, option)).length
  return options.reduce((best, option) =>
    count(option) > count(best) ? option : best,
  )
}

/** The mapping with the formats the person did not choose, as the API answers it. */
export function completeMapping(
  { file, rows }: Statement,
  mapping: ImportMapping,
): ImportMapping {
  const { dateColumn, amountColumn, debitColumn, creditColumn } = mapping
  const cellsOf = (...columns: (number | undefined)[]) =>
    rows.flatMap(({ cells }) =>
      columns.map((column) =>
        column === undefined ? '' : (cells[column] ?? ''),
      ),
    )
  return {
    ...mapping,
    dateFormat:
      mapping.dateFormat ??
      guess(
        dateFormats,
        cellsOf(dateColumn),
        (cell, format) => readDay(cell, format) !== undefined,
      ),
    decimalSeparator:
      mapping.decimalSeparator ??
      guess<ImportDecimalSeparator>(
        file.separator === 'COMMA' ? ['POINT', 'COMMA'] : ['COMMA', 'POINT'],
        cellsOf(amountColumn, debitColumn, creditColumn),
        (cell, mark) => readCents(cell, mark) !== undefined,
      ),
  }
}

/** Every row as a complete `mapping` reads it. */
export function readRows(
  { file, rows }: Statement,
  mapping: ImportMapping,
): ReadRow[] {
  return rows.map(({ line, cells }) => {
    // Some banks end the rows, but not the column names, with a separator.
    const extra = cells.slice(file.columns.length)
    if (
      cells.length < file.columns.length ||
      extra.some((cell) => cell.trim() !== '')
    ) {
      return { line, problem: 'COLUMNS' }
    }
    const occurredOn = readDay(
      cells[mapping.dateColumn],
      mapping.dateFormat ?? 'DAY_MONTH_YEAR',
    )
    if (occurredOn === undefined) {
      return { line, problem: 'DATE' }
    }
    // The app's own export puts a ' before what a spreadsheet would run as a formula.
    const description = cells[mapping.descriptionColumn]
      .trim()
      .replace(/^'(?=[=+\-@])/, '')
      .slice(0, 200)
    if (description === '') {
      return { line, problem: 'DESCRIPTION' }
    }
    const cents = centsOf(cells, mapping)
    if (cents === undefined) {
      return { line, problem: 'AMOUNT' }
    }
    if (cents === 0) {
      return { line, problem: 'ZERO_AMOUNT' }
    }
    const category =
      mapping.categoryColumn === undefined
        ? ''
        : cells[mapping.categoryColumn].trim()
    return { line, occurredOn, description, cents, category }
  })
}

function centsOf(cells: string[], mapping: ImportMapping) {
  const { amountColumn, debitColumn, creditColumn, moneyOut } = mapping
  const decimal = mapping.decimalSeparator ?? 'COMMA'
  if (amountColumn !== undefined) {
    const cents = readCents(cells[amountColumn], decimal)
    return cents !== undefined && moneyOut === 'PLUS' ? -cents : cents
  }
  const [debit, credit] = [cells[debitColumn!], cells[creditColumn!]]
  const orZero = (cell: string) =>
    cell.trim() === '' ? 0 : readCents(cell, decimal)
  const [out, into] = [orZero(debit), orZero(credit)]
  // One of the two is blank or zero; a debit may have a minus sign, a credit may not.
  if (
    (debit.trim() === '' && credit.trim() === '') ||
    out === undefined ||
    into === undefined ||
    (out !== 0 && into !== 0) ||
    into < 0
  ) {
    return undefined
  }
  return into - Math.abs(out)
}
