import {
  addMonths,
  type Day,
  firstDayOf,
  lastDayOf,
  monthOf,
} from '@/lib/dates'

/** The periods the export dialog offers, as in the design canvas. */
export const exportPeriods = [
  'thisMonth',
  'lastMonth',
  'thisYear',
  'custom',
] as const

export type ExportPeriod = (typeof exportPeriods)[number]

/** The first and the last day of a period, both included. */
export type Days = { from: Day; to: Day }

/**
 * The days of a period the dialog names, on the calendar of `today`. Whole months and the whole
 * year, as the person reads "this month": days still to come simply have no transactions.
 */
export function periodDays(
  period: Exclude<ExportPeriod, 'custom'>,
  today: Day,
): Days {
  const month = monthOf(today)
  switch (period) {
    case 'thisMonth':
      return { from: firstDayOf(month), to: lastDayOf(month) }
    case 'lastMonth': {
      const last = addMonths(month, -1)
      return { from: firstDayOf(last), to: lastDayOf(last) }
    }
    case 'thisYear': {
      const year = today.slice(0, 4)
      return { from: `${year}-01-01`, to: `${year}-12-31` }
    }
  }
}

/** Where "Custom" starts: last month and this one up to today, a period "Last month" does not cover. */
export function customDays(today: Day): Days {
  return { from: firstDayOf(addMonths(monthOf(today), -1)), to: today }
}

/** The name the API gives the file too, which says the period. */
export function exportFileName({ from, to }: Days) {
  return `moneytrail-transactions-${from}-${to}.csv`
}

const BYTE_ORDER_MARK = 0xfeff

/**
 * The first `count` lines of a CSV file, without the byte order mark that starts it or the line
 * ends: what a text editor shows of the file. A quoted cell with a line break shows as two lines,
 * as it does there.
 */
export function firstLines(text: string, count: number) {
  const body = text.charCodeAt(0) === BYTE_ORDER_MARK ? text.slice(1) : text
  return body
    .split(/\r?\n/, count + 1)
    .filter((line) => line !== '')
    .slice(0, count)
}

/** Saves `file` as `name` through the browser's downloads, as a link the person clicked would. */
export function saveFile(file: Blob, name: string) {
  const url = URL.createObjectURL(file)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.hidden = true
  document.body.append(link)
  link.click()
  link.remove()
  // Not at once: some browsers cancel a download whose address is revoked before it starts.
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
