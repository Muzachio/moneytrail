import { fireEvent, screen } from '@testing-library/react'

/**
 * An invented statement of October's checking account, as Portuguese banks write them. Its second
 * row is the Groceries the account already has, and its last one is no transaction.
 */
export const OCTOBER_STATEMENT = [
  'Data Mov.;Data Valor;Descrição;Débito;Crédito;Saldo',
  '21-10-2026;21-10-2026;TRF DE LOJA DE TESTE;;12,30;1.012,30',
  '24-10-2026;24-10-2026;SUPERMERCADO;38,72;;973,58',
  '24-10-2026;24-10-2026;CAFE DA ESQUINA;2,50;;971,08',
  '25-10-2026;25-10-2026;TRF PARA POUPANCA;75,00;;896,08',
  'Total;;;;;896,08',
].join('\r\n')

export function statementFile(
  text: string | Uint8Array<ArrayBuffer>,
  name = 'statement.csv',
) {
  return new File([text], name, { type: 'text/csv' })
}

/** Picks a file in the import's first step, whose field has no label but the drop zone's text. */
export async function pickStatement(file: File) {
  const input = await screen.findByLabelText<HTMLInputElement>(
    /CSV file from your bank|Choose another file/,
  )
  const files = Object.assign([file], {
    item: (index: number) => [file][index],
  })
  fireEvent.change(input, { target: { files } })
}

/** Says what each column of `OCTOBER_STATEMENT` holds, but for the ones nobody needs. */
export function mapOctoberColumns() {
  for (const [column, role] of [
    ['Data Mov.', 'date'],
    ['Descrição', 'description'],
    ['Débito', 'debit'],
    ['Crédito', 'credit'],
  ]) {
    choose(`What the column ${column} holds`, role)
  }
}

export function choose(label: string | RegExp, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } })
}
