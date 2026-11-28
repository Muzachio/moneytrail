import { describe, expect, it } from 'vitest'
import { accountTypeForCategoryName } from './savingWords'

describe('accountTypeForCategoryName', () => {
  it('knows saving names, whatever the case, accents and spaces around them', () => {
    for (const name of [
      'Poupança',
      'poupanca',
      '  POUPANÇAS ',
      'Aforro',
      'Savings',
    ]) {
      expect(accountTypeForCategoryName(name)).toBe('SAVINGS')
    }
  })

  it('knows investing names in both languages', () => {
    for (const name of [
      'Investimentos',
      'investimento',
      'PPR',
      'ETFs',
      'Ações',
      'Bolsa',
      'Cripto',
      'Investments',
      'Stocks',
      'crypto',
    ]) {
      expect(accountTypeForCategoryName(name)).toBe('INVESTMENT')
    }
  })

  it('leaves alone names that only contain one of the words, and ordinary expenses', () => {
    for (const name of [
      'Comissões de investimento',
      'Investment fees',
      'Broker fees',
      'Food',
      '',
    ]) {
      expect(accountTypeForCategoryName(name)).toBeUndefined()
    }
  })
})
