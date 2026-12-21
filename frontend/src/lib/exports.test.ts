import { describe, expect, it } from 'vitest'
import { customDays, exportFileName, firstLines, periodDays } from './exports'

describe('periodDays', () => {
  it('takes whole months, days still to come included', () => {
    expect(periodDays('thisMonth', '2026-10-25')).toEqual({
      from: '2026-10-01',
      to: '2026-10-31',
    })
    expect(periodDays('thisMonth', '2028-02-10')).toEqual({
      from: '2028-02-01',
      to: '2028-02-29',
    })
  })

  it('goes back to December of the year before from January', () => {
    expect(periodDays('lastMonth', '2027-01-05')).toEqual({
      from: '2026-12-01',
      to: '2026-12-31',
    })
  })

  it('takes the whole calendar year', () => {
    expect(periodDays('thisYear', '2026-10-25')).toEqual({
      from: '2026-01-01',
      to: '2026-12-31',
    })
  })
})

describe('customDays', () => {
  it('starts with last month and this one up to today', () => {
    expect(customDays('2026-12-27')).toEqual({
      from: '2026-11-01',
      to: '2026-12-27',
    })
  })
})

describe('exportFileName', () => {
  it('says the period, as the API does', () => {
    expect(exportFileName({ from: '2026-11-01', to: '2026-11-30' })).toBe(
      'moneytrail-transactions-2026-11-01-2026-11-30.csv',
    )
  })
})

describe('firstLines', () => {
  const file = `${String.fromCharCode(0xfeff)}Date,Type\r\n2026-11-29,Expense\r\n2026-11-28,Income\r\n`

  it('leaves out the byte order mark and the line ends', () => {
    expect(firstLines(file, 5)).toEqual([
      'Date,Type',
      '2026-11-29,Expense',
      '2026-11-28,Income',
    ])
  })

  it('stops after as many lines as asked', () => {
    expect(firstLines(file, 2)).toEqual(['Date,Type', '2026-11-29,Expense'])
  })

  it('reads a file without the mark or with plain line feeds too', () => {
    expect(firstLines('Data;Tipo\n2026-11-29;Despesa', 5)).toEqual([
      'Data;Tipo',
      '2026-11-29;Despesa',
    ])
    expect(firstLines('', 5)).toEqual([])
  })
})
