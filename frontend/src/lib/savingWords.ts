import type { AccountType } from '@/api/accounts'

/**
 * Names that, as the whole name of an expense category, mean money the person still has: saved or
 * invested, which is a transfer to an account, not spending (#121, #128). Only whole names, so
 * "Comissões de investimento", a real cost, never matches. Compared without case, accents or
 * spaces around them.
 */
const savingWords = ['poupanca', 'poupancas', 'aforro', 'savings']

const investingWords = [
  'investimento',
  'investimentos',
  // Plano Poupança Reforma, Portugal's retirement savings plans, held at an insurer or a fund.
  'ppr',
  'etf',
  'etfs',
  'acoes',
  'bolsa',
  'cripto',
  'criptomoedas',
  'investment',
  'investments',
  'stocks',
  'crypto',
]

function normalized(name: string) {
  return name
    .trim()
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
}

/** The account types for money the person keeps. */
export type SavingAccountType = Extract<AccountType, 'SAVINGS' | 'INVESTMENT'>

/**
 * The type of account that money called `name` belongs in, or undefined for an ordinary expense.
 */
export function accountTypeForCategoryName(
  name: string,
): SavingAccountType | undefined {
  const word = normalized(name)
  if (savingWords.includes(word)) {
    return 'SAVINGS'
  }
  if (investingWords.includes(word)) {
    return 'INVESTMENT'
  }
  return undefined
}
