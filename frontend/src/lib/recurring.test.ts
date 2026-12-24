import { describe, expect, it } from 'vitest'
import { i18n } from '@/i18n/i18n'
import type { RecurringRule } from '@/api/recurring'
import {
  cadence,
  comingUp,
  earliestStart,
  firstOnOrAfter,
  occurrence,
  occurrencesBetween,
  savingSummary,
  type Schedule,
  whatSavingRecords,
} from './recurring'

const monthlyOn31: Schedule = { frequency: 'MONTHLY', startsOn: '2026-01-31' }

function rule(overrides: Partial<RecurringRule>): RecurringRule {
  return {
    id: 'rule',
    type: 'EXPENSE',
    amount: { amountMinor: 1000, currency: 'EUR' },
    description: 'Rule',
    frequency: 'MONTHLY',
    startsOn: '2026-01-01',
    status: 'ACTIVE',
    createdAt: '2026-01-01T10:00:00Z',
    ...overrides,
  }
}

describe('the days of a rule, as the API counts them', () => {
  it('falls on the last day of a shorter month, and on the 31st again after it', () => {
    expect([0, 1, 2, 3, 13].map((k) => occurrence(monthlyOn31, k))).toEqual([
      '2026-01-31',
      '2026-02-28',
      '2026-03-31',
      '2026-04-30',
      '2027-02-28',
    ])
  })

  it('falls on 28 February in the years without a 29th', () => {
    const leap: Schedule = { frequency: 'YEARLY', startsOn: '2028-02-29' }
    expect([0, 1, 4].map((k) => occurrence(leap, k))).toEqual([
      '2028-02-29',
      '2029-02-28',
      '2032-02-29',
    ])
  })

  it('finds the first occurrence on or after a day', () => {
    const weekly: Schedule = { frequency: 'WEEKLY', startsOn: '2026-10-02' }
    expect(firstOnOrAfter(weekly, '2026-09-01')).toBe('2026-10-02')
    expect(firstOnOrAfter(weekly, '2026-10-09')).toBe('2026-10-09')
    expect(firstOnOrAfter(weekly, '2026-10-10')).toBe('2026-10-16')
    expect(firstOnOrAfter(monthlyOn31, '2026-02-28')).toBe('2026-02-28')
    expect(firstOnOrAfter(monthlyOn31, '2026-03-01')).toBe('2026-03-31')
  })

  it('lists the occurrences between two days, within the end', () => {
    const ending = { ...monthlyOn31, endsOn: '2026-04-29' }
    expect(occurrencesBetween(ending, '2026-01-01', '2026-12-31')).toEqual([
      '2026-01-31',
      '2026-02-28',
      '2026-03-31',
    ])
  })
})

describe('what saving a new rule records', () => {
  const today = '2026-10-25'

  it('records the occurrences due by today at once, and says which is next', () => {
    expect(
      whatSavingRecords(
        { frequency: 'MONTHLY', startsOn: '2026-09-20' },
        today,
      ),
    ).toEqual({ now: ['2026-09-20', '2026-10-20'], next: '2026-11-20' })
  })

  it('records today when the rule starts today, and nothing for a later start', () => {
    expect(
      whatSavingRecords({ frequency: 'YEARLY', startsOn: today }, today),
    ).toEqual({ now: [today], next: '2027-10-25' })
    expect(
      whatSavingRecords({ frequency: 'WEEKLY', startsOn: '2026-11-02' }, today),
    ).toEqual({ now: [], next: '2026-11-02' })
  })

  it('says the last one, and no next one once the end has passed', () => {
    expect(
      whatSavingRecords(
        { frequency: 'WEEKLY', startsOn: '2026-10-02', endsOn: '2026-11-28' },
        today,
      ),
    ).toEqual({
      now: ['2026-10-02', '2026-10-09', '2026-10-16', '2026-10-23'],
      next: '2026-10-30',
      last: '2026-11-27',
    })
    expect(
      whatSavingRecords(
        { frequency: 'MONTHLY', startsOn: '2026-08-01', endsOn: '2026-09-15' },
        today,
      ),
    ).toEqual({ now: ['2026-08-01', '2026-09-01'], last: '2026-09-01' })
  })

  it('starts a year before today at the earliest, a leap day included', () => {
    expect(earliestStart(today)).toBe('2025-10-25')
    expect(earliestStart('2028-02-29')).toBe('2027-02-28')
  })

  it('says it in words, with the dates written out', () => {
    const t = i18n.getFixedT('en')
    expect(
      savingSummary(
        { frequency: 'MONTHLY', startsOn: '2026-09-20' },
        today,
        'en',
        t,
      ),
    ).toBe(
      'Saving records 2 transactions now, from 20 September 2026 to 20 October 2026. The next one is on Friday 20 November 2026.',
    )
    expect(
      savingSummary({ frequency: 'YEARLY', startsOn: today }, today, 'en', t),
    ).toBe(
      'Saving records this one now. The next one is on Monday 25 October 2027.',
    )
    expect(
      savingSummary(
        { frequency: 'WEEKLY', startsOn: '2026-11-02', endsOn: '2026-11-02' },
        today,
        'en',
        t,
      ),
    ).toBe(
      'Saving records nothing yet. The only one is on Monday 2 November 2026.',
    )
    expect(
      savingSummary(
        { frequency: 'MONTHLY', startsOn: '2026-08-01', endsOn: '2026-09-15' },
        today,
        'en',
        t,
      ),
    ).toBe(
      'Saving records 2 transactions now, from 1 August 2026 to 1 September 2026. There are none after them.',
    )
  })
})

describe('when a rule repeats, in words', () => {
  const en = i18n.getFixedT('en')
  const pt = i18n.getFixedT('pt-PT')

  it('names the weekday, the day of the month or the date', () => {
    expect(
      cadence({ frequency: 'WEEKLY', startsOn: '2026-10-23' }, 'en', en),
    ).toBe('Every Friday')
    expect(
      [
        '2026-10-01',
        '2026-10-02',
        '2026-10-03',
        '2026-10-11',
        '2026-10-22',
      ].map((startsOn) =>
        cadence({ frequency: 'MONTHLY', startsOn }, 'en', en),
      ),
    ).toEqual([
      'Every month on the 1st',
      'Every month on the 2nd',
      'Every month on the 3rd',
      'Every month on the 11th',
      'Every month on the 22nd',
    ])
    expect(
      cadence({ frequency: 'YEARLY', startsOn: '2026-03-14' }, 'en', en),
    ).toBe('Every year on 14 March')
  })

  it('says where a day that some months or years lack falls', () => {
    expect(cadence(monthlyOn31, 'en', en)).toBe(
      'Every month on the 31st, or on its last day when it has fewer',
    )
    expect(
      cadence({ frequency: 'YEARLY', startsOn: '2028-02-29' }, 'en', en),
    ).toBe('Every year on 29 February, or on 28 February in the other years')
  })

  it('reads as Portuguese, with "ao" before Saturday and Sunday', () => {
    expect(
      cadence({ frequency: 'WEEKLY', startsOn: '2026-10-23' }, 'pt-PT', pt),
    ).toBe('Todas as semanas, à sexta-feira')
    expect(
      cadence({ frequency: 'WEEKLY', startsOn: '2026-10-24' }, 'pt-PT', pt),
    ).toBe('Todas as semanas, ao sábado')
    expect(
      cadence({ frequency: 'MONTHLY', startsOn: '2026-10-01' }, 'pt-PT', pt),
    ).toBe('Todos os meses, no dia 1')
  })
})

describe('coming up', () => {
  it('lists the active rules’ next 30 days by day, from their next one', () => {
    const rules = [
      rule({ id: 'rent', startsOn: '2026-01-01', nextOn: '2026-11-01' }),
      rule({
        id: 'weekly',
        frequency: 'WEEKLY',
        startsOn: '2026-10-02',
        nextOn: '2026-10-30',
        endsOn: '2026-11-13',
      }),
      rule({ id: 'paused', status: 'PAUSED', startsOn: '2026-01-26' }),
      rule({ id: 'later', startsOn: '2026-01-25', nextOn: '2026-11-25' }),
    ]
    expect(
      comingUp(rules, '2026-10-25').map(({ day, rule }) => [day, rule.id]),
    ).toEqual([
      ['2026-10-30', 'weekly'],
      ['2026-11-01', 'rent'],
      ['2026-11-06', 'weekly'],
      ['2026-11-13', 'weekly'],
    ])
  })
})
