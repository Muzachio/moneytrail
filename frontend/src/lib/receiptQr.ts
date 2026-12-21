/**
 * The fiscal QR code of a Portuguese receipt: fields such as `A:509421733`, a letter (and a digit for
 * the tax bases by rate, `I1`…`K8`), a colon and a value, separated by `*`
 * (docs/adr/0019-receipts-from-the-fiscal-qr-code.md).
 */

/** The buyer's tax ID (B) and country (C): they identify the person, so they never leave the device. */
const BUYER_FIELDS = new Set(['B', 'C'])

/** What comes before a field's first colon, the field's name. */
function fieldName(part: string): string | undefined {
  const colon = part.indexOf(':')
  return colon > 0 ? part.slice(0, colon).trim().toUpperCase() : undefined
}

/**
 * The code's text without the buyer's tax ID and country (fields B and C), as the API is sent it:
 * the server would drop them too, but they would still have crossed the network and reached its
 * request handling (ADR-0019). Every other field stays as it was, in its order, so the server reads
 * the same receipt. A field name is compared ignoring spaces and case, so that no spelling of B or C
 * gets through.
 */
export function withoutBuyer(text: string): string {
  return text
    .trim()
    .split('*')
    .filter((part) => {
      const name = fieldName(part)
      return name === undefined || !BUYER_FIELDS.has(name)
    })
    .join('*')
}

const FIELD = /^[A-Z][0-9]?:/

/**
 * Whether a code has the shape of a receipt's: fields separated by `*`, the merchant's tax ID (A)
 * among them. Any other code, such as a web address or a Wi-Fi password, is not sent to the API at
 * all: it is none of its business. The API still checks every field of one that is.
 */
export function looksLikeReceipt(text: string): boolean {
  const parts = text
    .trim()
    .split('*')
    .filter((part) => part !== '')
  return (
    parts.every((part) => FIELD.test(part)) &&
    parts.some((part) => part.startsWith('A:'))
  )
}

/** A tax ID as it is printed and read aloud, in groups of three digits: `509 421 733`. */
export function formatTaxId(taxId: string): string {
  return /^[0-9]{9}$/.test(taxId)
    ? taxId.replace(/(\d{3})(?=\d)/g, '$1 ')
    : taxId
}
