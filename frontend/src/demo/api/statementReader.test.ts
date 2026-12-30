import { describe, expect, it } from 'vitest'
import type { ImportMapping } from '@/api/imports'
import { completeMapping, readRows, readStatement } from './statementReader'

const utf8 = (text: string) => new TextEncoder().encode(text)
/** Windows-1252, for characters that it and Latin-1 write alike. */
const windows1252 = (text: string) =>
  Uint8Array.from(text, (character) => character.charCodeAt(0))

const oneAmount: ImportMapping = {
  dateColumn: 0,
  descriptionColumn: 1,
  amountColumn: 2,
  moneyOut: 'MINUS',
}

function read(text: string, mapping = oneAmount) {
  const statement = readStatement(utf8(text))
  const complete = completeMapping(statement, mapping)
  return {
    ...statement,
    mapping: complete,
    read: readRows(statement, complete),
  }
}

function refusal(bytes: Uint8Array) {
  try {
    readStatement(bytes)
  } catch (error) {
    return (error as { code: string }).code
  }
  return undefined
}

describe('readStatement', () => {
  it('finds the encoding, the separator and the column names below what the bank writes first', () => {
    const { file } = readStatement(
      windows1252(
        'Conta de teste\nPeríodo;outubro\n\nData;Descrição;Valor\n01-10-2026;Café;-1,20\n02-10-2026;Pão;-0,90\n',
      ),
    )

    expect(file).toEqual({
      encoding: 'WINDOWS_1252',
      separator: 'SEMICOLON',
      columns: ['Data', 'Descrição', 'Valor'],
      rowCount: 2,
      firstRows: [
        ['01-10-2026', 'Café', '-1,20'],
        ['02-10-2026', 'Pão', '-0,90'],
      ],
    })
  })

  it('reads quoted cells, and says the line each row starts on', () => {
    const { file, read: rows } = read(
      'Date,Description,Amount\n2026-10-01,"Lunch, and\ncoffee ""to go""",-9.80\n2026-10-02,Tea,-1.00\n',
    )

    expect(file.encoding).toBe('UTF_8')
    expect(file.separator).toBe('COMMA')
    expect(rows).toEqual([
      expect.objectContaining({
        line: 2,
        description: 'Lunch, and\ncoffee "to go"',
        cents: -980,
      }),
      expect.objectContaining({ line: 4, description: 'Tea', cents: -100 }),
    ])
  })

  it.each([
    ['is no text', Uint8Array.of(80, 75, 3, 4, 0, 0), 'import_file_unreadable'],
    [
      'has no column names',
      utf8('01-10-2026;Tea;-1,00\n02-10-2026;Tea;-1,00\n'),
      'import_header_missing',
    ],
    ['has no rows', utf8('Date;Description;Amount\n'), 'import_file_empty'],
    [
      'has too many rows',
      utf8(`Date;Text;Amount\n${'01-10-2026;Tea;-1,00\n'.repeat(5001)}`),
      'import_too_many_rows',
    ],
  ])('refuses a file that %s', (_, bytes, code) => {
    expect(refusal(bytes)).toBe(code)
  })
})

describe('readRows', () => {
  it.each([
    ['25-10-2026', '-1.874,99', 'DAY_MONTH_YEAR', 'COMMA'],
    ['10/25/2026', '-1,874.99', 'MONTH_DAY_YEAR', 'POINT'],
    ['2026-10-25', '-1874.99 EUR', 'YEAR_MONTH_DAY', 'POINT'],
    ['25.10.26', '1 874,99-', 'DAY_MONTH_YEAR', 'COMMA'],
  ])(
    'guesses how %s and %s are written',
    (date, amount, dateFormat, decimalSeparator) => {
      const { mapping, read: rows } = read(
        `Date;Text;Amount\n${date};Laptop;${amount}\n`,
      )

      expect(mapping).toMatchObject({ dateFormat, decimalSeparator })
      expect(rows).toEqual([
        {
          line: 2,
          occurredOn: '2026-10-25',
          description: 'Laptop',
          cents: -187499,
          category: '',
        },
      ])
    },
  )

  it('takes amounts with no sign as money out when the person says so', () => {
    const { read: rows } = read(
      'Date;Text;Amount\n25-10-2026;Card purchase;12,5\n26-10-2026;Card refund;-3\n',
      { ...oneAmount, moneyOut: 'PLUS' },
    )

    expect(rows.map((row) => 'cents' in row && row.cents)).toEqual([-1250, 300])
  })

  it('says why a row cannot be read', () => {
    const { read: rows } = read(
      [
        'Date;Text;Out;In',
        '01-10-2026;Tea;1,00;',
        '31-02-2026;Tea;1,00;',
        '01-10-2026;;1,00;',
        '01-10-2026;Tea;;',
        '01-10-2026;Tea;1,00;2,00',
        '01-10-2026;Tea;0,00;0,00',
        'Total;1,00',
      ].join('\n'),
      { dateColumn: 0, descriptionColumn: 1, debitColumn: 2, creditColumn: 3 },
    )

    expect(rows.map((row) => 'problem' in row && row.problem)).toEqual([
      false,
      'DATE',
      'DESCRIPTION',
      'AMOUNT',
      'AMOUNT',
      'ZERO_AMOUNT',
      'COLUMNS',
    ])
  })
})
