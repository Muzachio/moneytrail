import type { Language } from '@/i18n/language'
import { addDays, type Day } from '@/lib/dates'

const texts = {
  en: {
    fileName: 'example-statement.csv',
    columns: 'Date;Value date;Description;Debit;Credit;Balance',
    bakery: 'CARD PURCHASE BAKERY',
    received: 'INSTANT TRANSFER FROM RITA',
    parking: 'CARD PURCHASE PARKING',
    saved: 'TRANSFER TO SAVINGS',
  },
  'pt-PT': {
    fileName: 'extrato-de-exemplo.csv',
    columns: 'Data Mov.;Data Valor;Descrição;Débito;Crédito;Saldo',
    bakery: 'COMPRA CARTAO PADARIA',
    received: 'TRF IMEDIATA DE RITA',
    parking: 'COMPRA CARTAO ESTACIONAMENTO',
    saved: 'TRF PARA POUPANCA',
  },
} satisfies Record<Language, Record<string, string>>

/**
 * An invented statement of the demo's main account, as Portuguese banks write them: money out and in
 * apart, with a balance nobody needs. One of its rows is a purchase the demo already has, and one a
 * transfer between Ana's accounts.
 */
export function exampleStatement(language: Language, today: Day): File {
  const text = texts[language]
  const rows: [daysAgo: number, description: string, cents: number][] = [
    [6, text.bakery, -465],
    [5, text.received, 1850],
    [4, text.parking, -320],
    [3, text.saved, -5000],
    [2, text.bakery, -390],
    // What the demo's receipt already recorded.
    [1, 'MERCEARIA RIBEIRO', -3872],
  ]
  let balance = 125000
  const lines = rows.map(([daysAgo, description, cents]) => {
    const day = addDays(today, -daysAgo).split('-').reverse().join('-')
    balance += cents
    const amounts = cents < 0 ? [written(-cents), ''] : ['', written(cents)]
    return [day, day, description, ...amounts, written(balance)].join(';')
  })
  return new File([[text.columns, ...lines, ''].join('\r\n')], text.fileName, {
    type: 'text/csv',
  })
}

/** 125000 cents → `1.250,00`. */
function written(cents: number) {
  const digits = String(cents).padStart(3, '0')
  const units = digits.slice(0, -2).replace(/\B(?=(\d{3})+$)/g, '.')
  return `${units},${digits.slice(-2)}`
}
