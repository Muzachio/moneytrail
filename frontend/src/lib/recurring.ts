import type { TFunction } from 'i18next'
import type { RecurringFrequency, RecurringRule } from '@/api/recurring'
import { addDays, type Day, formatDay } from '@/lib/dates'

/** In the order of the dialog's Repeat switch, after Never, as in the design canvas. */
export const frequencies = [
  'WEEKLY',
  'MONTHLY',
  'YEARLY',
] as const satisfies readonly RecurringFrequency[]

export function isFrequency(text: unknown): text is RecurringFrequency {
  return frequencies.some((frequency) => frequency === text)
}

/** When a rule repeats: how often, from which day, and until which day if it has an end. */
export type Schedule = {
  frequency: RecurringFrequency
  startsOn: Day
  endsOn?: Day
}

/** The id of a rule's row in the Recurring tab, which a link to the rule scrolls to. */
export function ruleElementId(ruleId: string) {
  return `rule-${ruleId}`
}

/**
 * Where a rule is: its row in the Recurring tab. A transaction it recorded links there, and the
 * app goes there once a rule is saved.
 */
export function ruleLocation(ruleId: string) {
  return {
    pathname: '/transactions/recurring',
    hash: `#${ruleElementId(ruleId)}`,
  }
}

export function scheduleOf(
  rule: Pick<RecurringRule, 'frequency' | 'startsOn' | 'endsOn'>,
): Schedule {
  return {
    frequency: rule.frequency,
    startsOn: rule.startsOn,
    ...(rule.endsOn !== undefined && { endsOn: rule.endsOn }),
  }
}

function parts(day: Day) {
  const [year, month, date] = day.split('-').map(Number)
  return { year, month, date }
}

function dayOf(year: number, month: number, date: number): Day {
  return [
    String(year).padStart(4, '0'),
    String(month).padStart(2, '0'),
    String(date).padStart(2, '0'),
  ].join('-')
}

function daysInMonth(year: number, month: number) {
  // Day 0 of the next month is the last day of this one.
  return new Date(Date.UTC(year, month, 0)).getUTCDate()
}

/** `day` moved by `months`, on the month's last day when it has fewer days: Java's `plusMonths`. */
function plusMonths(day: Day, months: number): Day {
  const { year, month, date } = parts(day)
  const index = year * 12 + month - 1 + months
  const newYear = Math.floor(index / 12)
  const newMonth = index - newYear * 12 + 1
  return dayOf(
    newYear,
    newMonth,
    Math.min(date, daysInMonth(newYear, newMonth)),
  )
}

function daysBetween(from: Day, to: Day) {
  // A date alone is read as UTC midnight, so no daylight saving change adds or takes an hour.
  return Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000)
}

function monthsBetween(from: Day, to: Day) {
  const a = parts(from)
  const b = parts(to)
  return (b.year - a.year) * 12 + b.month - a.month
}

/**
 * The occurrence number `k`, the first being 0, as the API counts them (recurring's `Schedule`):
 * `k` weeks, months or years after the start, counted from it and not from the one before, so a
 * rule on the 31st falls on the 30th of a shorter month and on the 31st again after it, and one on
 * 29 February on the 28th in the years that have none.
 */
export function occurrence({ frequency, startsOn }: Schedule, k: number): Day {
  switch (frequency) {
    case 'WEEKLY':
      return addDays(startsOn, 7 * k)
    case 'MONTHLY':
      return plusMonths(startsOn, k)
    case 'YEARLY':
      return plusMonths(startsOn, 12 * k)
  }
}

/**
 * The number of the occurrence in `day`'s month or year, which may fall before or after `day`
 * (each month or year from the start has exactly one), or of the week that ends on or after it.
 */
function periodOf(schedule: Schedule, day: Day, roundWeeks: 'up' | 'down') {
  const { frequency, startsOn } = schedule
  switch (frequency) {
    case 'WEEKLY': {
      const weeks = daysBetween(startsOn, day) / 7
      return roundWeeks === 'up' ? Math.ceil(weeks) : Math.floor(weeks)
    }
    case 'MONTHLY':
      return monthsBetween(startsOn, day)
    case 'YEARLY':
      return parts(day).year - parts(startsOn).year
  }
}

/** The first occurrence on or after `day`, whether or not it is past the end. */
export function firstOnOrAfter(schedule: Schedule, day: Day): Day {
  if (day <= schedule.startsOn) {
    return schedule.startsOn
  }
  const k = periodOf(schedule, day, 'up')
  const candidate = occurrence(schedule, k)
  return candidate < day ? occurrence(schedule, k + 1) : candidate
}

/** The last occurrence on or before `day`, none before the first. */
function lastOnOrBefore(schedule: Schedule, day: Day): Day | undefined {
  if (day < schedule.startsOn) {
    return undefined
  }
  const k = periodOf(schedule, day, 'down')
  const candidate = occurrence(schedule, k)
  return candidate > day ? occurrence(schedule, k - 1) : candidate
}

function includes({ endsOn }: Schedule, day: Day) {
  return endsOn === undefined || day <= endsOn
}

/** The occurrences from `from` to `to`, both included, within the end. */
export function occurrencesBetween(
  schedule: Schedule,
  from: Day,
  to: Day,
): Day[] {
  const days: Day[] = []
  for (
    let day = firstOnOrAfter(schedule, from);
    day <= to && includes(schedule, day);
    day = firstOnOrAfter(schedule, addDays(day, 1))
  ) {
    days.push(day)
  }
  return days
}

/**
 * What saving a new rule records, as the API does: every occurrence due by `today` at once, then
 * each of the others early on its day. `next` is the first of those, unless the rule ends before
 * it, and `last` the last one of a rule with an end.
 */
export type FirstRecording = { now: Day[]; next?: Day; last?: Day }

export function whatSavingRecords(
  schedule: Schedule,
  today: Day,
): FirstRecording {
  const now = occurrencesBetween(schedule, schedule.startsOn, today)
  const latest = now.at(-1)
  const after =
    latest === undefined
      ? schedule.startsOn
      : firstOnOrAfter(schedule, addDays(latest, 1))
  const last =
    schedule.endsOn === undefined
      ? undefined
      : lastOnOrBefore(schedule, schedule.endsOn)
  return {
    now,
    ...(includes(schedule, after) && { next: after }),
    ...(last !== undefined && { last }),
  }
}

/**
 * The earliest day a new rule may start on: a year before today. The API records at once the
 * occurrences due by today, so it refuses an earlier start (`invalid_period`).
 */
export function earliestStart(today: Day): Day {
  return plusMonths(today, -12)
}

/** An occurrence still to come, for the Recurring tab's "Coming up". */
export type Upcoming = { day: Day; rule: RecurringRule }

/**
 * The occurrences of the active rules from their next one to `days` days after today, by day, and
 * in the order the rules were made on the same day.
 */
export function comingUp(
  rules: readonly RecurringRule[],
  today: Day,
  days = 30,
): Upcoming[] {
  const to = addDays(today, days)
  return rules
    .flatMap((rule) =>
      rule.status === 'ACTIVE' && rule.nextOn !== undefined
        ? occurrencesBetween(scheduleOf(rule), rule.nextOn, to).map((day) => ({
            day,
            rule,
          }))
        : [],
    )
    .sort((a, b) => a.day.localeCompare(b.day))
}

/** "Friday, 1 January 2027", "sexta-feira, 1 de janeiro de 2027". */
export function longDay(day: Day, language: string) {
  return formatDay(day, language, {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
  })
}

/** English's ordinal endings, as Intl names their forms; Portuguese writes the number alone. */
function ordinal(date: number, language: string, t: TFunction) {
  const form = new Intl.PluralRules(language, { type: 'ordinal' }).select(date)
  return t(
    form === 'one' || form === 'two' || form === 'few'
      ? `recurring.ordinal.${form}`
      : 'recurring.ordinal.other',
    { day: date },
  )
}

/**
 * When a rule repeats, from its first day: "Every Friday", "Every month on the 20th", "Every year
 * on 20 November", and how the API moves a day that some months or years do not have.
 */
export function cadence(
  { frequency, startsOn }: Schedule,
  language: string,
  t: TFunction,
) {
  const { month, date } = parts(startsOn)
  switch (frequency) {
    case 'WEEKLY': {
      const weekday = formatDay(startsOn, language, { weekday: 'long' })
      const dayOfWeek = new Date(Date.parse(startsOn)).getUTCDay()
      // Portuguese says "ao sábado" and "ao domingo", but "à sexta-feira".
      return dayOfWeek === 0 || dayOfWeek === 6
        ? t('recurring.cadence.weeklyMasculine', { weekday })
        : t('recurring.cadence.weekly', { weekday })
    }
    case 'MONTHLY':
      return t(
        date > 28
          ? 'recurring.cadence.monthlyLate'
          : 'recurring.cadence.monthly',
        { day: ordinal(date, language, t) },
      )
    case 'YEARLY': {
      const dayAndMonth = formatDay(startsOn, language, {
        day: 'numeric',
        month: 'long',
      })
      return t(
        month === 2 && date === 29
          ? 'recurring.cadence.yearlyLeap'
          : 'recurring.cadence.yearly',
        { date: dayAndMonth },
      )
    }
  }
}

/**
 * What saving the rule records, said before it is saved: how many transactions at once (those due
 * by today, the API's), when the next one is, and when the last one is if it has an end.
 */
export function savingSummary(
  schedule: Schedule,
  today: Day,
  language: string,
  t: TFunction,
) {
  const { now, next, last } = whatSavingRecords(schedule, today)
  const dayOnly = (day: Day) =>
    formatDay(day, language, { day: 'numeric', month: 'long', year: 'numeric' })
  const first = now[0]
  const latest = now.at(-1)
  const sentences = [
    first === undefined || latest === undefined
      ? t('recurring.form.nothingNow')
      : now.length === 1
        ? t('recurring.form.thisOneNow')
        : t('recurring.form.manyNow', {
            count: now.length,
            from: dayOnly(first),
            to: dayOnly(latest),
          }),
  ]
  if (next === undefined) {
    sentences.push(
      now.length > 1
        ? t('recurring.form.noneAfter')
        : t('recurring.form.thatIsTheLast'),
    )
  } else if (next === last) {
    sentences.push(
      now.length === 0
        ? t('recurring.form.onlyOne', { date: longDay(next, language) })
        : t('recurring.form.nextIsLast', { date: longDay(next, language) }),
    )
  } else {
    const date = longDay(next, language)
    sentences.push(
      now.length === 0
        ? t('recurring.form.first', { date })
        : t('recurring.form.next', { date }),
    )
    if (last !== undefined) {
      sentences.push(
        t('recurring.form.last', { date: longDay(last, language) }),
      )
    }
  }
  return sentences.join(' ')
}
