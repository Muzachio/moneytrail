import type { Account } from '@/api/accounts'
import type { Category } from '@/api/categories'
import type { ExportQuery, Transaction } from '@/api/transactions'
import { i18n } from '@/i18n/i18n'
import type { Money } from '@/lib/money'
import { type fakeTransactions, Refused } from './fakeTransactions'

const formats = {
  en: {
    separator: ',',
    decimalMark: '.',
    columns: 'Date,Type,Description,Category,Account,Amount,Currency',
    types: { EXPENSE: 'Expense', INCOME: 'Income', TRANSFER: 'Transfer' },
  },
  'pt-PT': {
    separator: ';',
    decimalMark: ',',
    columns: 'Data;Tipo;Descrição;Categoria;Conta;Valor;Moeda',
    types: { EXPENSE: 'Despesa', INCOME: 'Receita', TRANSFER: 'Transferência' },
  },
} satisfies Record<
  string,
  {
    separator: string
    decimalMark: string
    columns: string
    types: Record<Transaction['type'], string>
  }
>

/**
 * `GET /v1/transactions/export` (#146): the transactions in effect from `from` to `to`, newest
 * first, one row for each account a transaction moves, in the format of the language.
 */
export function transactionsCsv(
  ledger: ReturnType<typeof fakeTransactions>,
  accounts: readonly Account[],
  categories: readonly Category[],
  { from, to, accountId, language }: ExportQuery,
) {
  if (to < from) {
    throw new Refused(400, 'invalid_period')
  }
  if (accountId !== undefined && !accounts.some(({ id }) => id === accountId)) {
    throw new Refused(422, 'account_not_found')
  }
  const { separator, decimalMark, columns, types } =
    formats[language === 'pt-PT' ? 'pt-PT' : 'en']

  /** Never run as a formula by a spreadsheet, and in quotes where it would break the row. */
  const text = (value: string) => {
    const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value
    return safe.includes(separator) || /["\r\n]/.test(safe)
      ? `"${safe.replaceAll('"', '""')}"`
      : safe
  }
  const amount = ({ amountMinor }: Money) => {
    const digits = String(Math.abs(amountMinor)).padStart(3, '0')
    const sign = amountMinor < 0 ? '-' : ''
    return `${sign}${digits.slice(0, -2)}${decimalMark}${digits.slice(-2)}`
  }
  const categoryName = (id: string | undefined) => {
    const category = categories.find((category) => category.id === id)
    return category?.key !== undefined
      ? i18n.getFixedT(language ?? 'en')(`categories.names.${category.key}`)
      : (category?.name ?? '')
  }

  const rows = ledger
    .inEffect()
    .filter(({ occurredOn }) => occurredOn >= from && occurredOn <= to)
    .flatMap((transaction) =>
      ledger
        .postings(transaction)
        .filter(
          (posting) =>
            accountId === undefined || posting.accountId === accountId,
        )
        .sort((a, b) => a.amount.amountMinor - b.amount.amountMinor)
        .flatMap((posting) => {
          const account = accounts.find(({ id }) => id === posting.accountId)
          return account === undefined
            ? []
            : [
                [
                  transaction.occurredOn,
                  types[transaction.type],
                  text(transaction.description),
                  text(categoryName(transaction.categoryId)),
                  text(account.name),
                  amount(posting.amount),
                  posting.amount.currency,
                ].join(separator),
              ]
        }),
    )
  // The byte order mark first, so that Excel reads the accents.
  return `${String.fromCharCode(0xfeff)}${[columns, ...rows].join('\r\n')}\r\n`
}
