import { describe, expect, it } from 'vitest'
import { formatTaxId, looksLikeReceipt, withoutBuyer } from './receiptQr'

// Invented: tax IDs with a valid check digit, a shop, a date and amounts that no receipt carries.
const BUYER_TAX_ID = '123456789'
const receipt = [
  'A:509421733',
  `B:${BUYER_TAX_ID}`,
  'C:PT',
  'D:FS',
  'E:N',
  'F:20261226',
  'G:FS 1A2026/4821',
  'H:JJ37MBKV-4821',
  'I1:PT',
  'I7:35.60',
  'I8:3.12',
  'N:3.12',
  'O:38.72',
  'Q:ab1C',
  'R:1234',
].join('*')

describe('withoutBuyer', () => {
  it('removes the buyer tax ID and country, and keeps every other field in its order', () => {
    expect(withoutBuyer(receipt)).toBe(
      'A:509421733*D:FS*E:N*F:20261226*G:FS 1A2026/4821*H:JJ37MBKV-4821*' +
        'I1:PT*I7:35.60*I8:3.12*N:3.12*O:38.72*Q:ab1C*R:1234',
    )
    expect(withoutBuyer(receipt)).not.toContain(BUYER_TAX_ID)
  })

  it('removes them wherever they are in the code', () => {
    expect(withoutBuyer(`B:${BUYER_TAX_ID}*A:509421733*O:38.72*C:PT`)).toBe(
      'A:509421733*O:38.72',
    )
  })

  it('removes them whatever their case or the spaces around their name', () => {
    expect(withoutBuyer(`A:509421733*b:${BUYER_TAX_ID}* C :PT*O:38.72`)).toBe(
      'A:509421733*O:38.72',
    )
  })

  it('keeps a value that only contains B: or C:', () => {
    expect(withoutBuyer('A:509421733*G:B:1/2*S:C:PT')).toBe(
      'A:509421733*G:B:1/2*S:C:PT',
    )
  })

  it('leaves a code without them as it was, apart from the spaces at its ends', () => {
    expect(withoutBuyer(' A:509421733*D:FS*O:38.72\n')).toBe(
      'A:509421733*D:FS*O:38.72',
    )
  })

  it('removes a buyer tax ID of anyone, the final consumer one included', () => {
    expect(withoutBuyer('A:509421733*B:999999990*C:PT*O:2.10')).toBe(
      'A:509421733*O:2.10',
    )
  })
})

describe('looksLikeReceipt', () => {
  it('takes the code of a receipt, with or without the buyer fields', () => {
    expect(looksLikeReceipt(receipt)).toBe(true)
    expect(looksLikeReceipt(withoutBuyer(receipt))).toBe(true)
    expect(looksLikeReceipt(`${receipt}*\n`)).toBe(true)
  })

  it('refuses codes that are not a receipt', () => {
    expect(looksLikeReceipt('https://example.com/menu')).toBe(false)
    expect(looksLikeReceipt('WIFI:S:Cafe;T:WPA;P:secret;;')).toBe(false)
    expect(looksLikeReceipt('')).toBe(false)
    // Fields, but no merchant: not a receipt's code.
    expect(looksLikeReceipt('D:FS*E:N*O:38.72')).toBe(false)
  })
})

describe('formatTaxId', () => {
  it('groups the nine digits by three', () => {
    expect(formatTaxId('509421733')).toBe('509 421 733')
  })

  it('leaves anything else as it is', () => {
    expect(formatTaxId('50942173')).toBe('50942173')
  })
})
