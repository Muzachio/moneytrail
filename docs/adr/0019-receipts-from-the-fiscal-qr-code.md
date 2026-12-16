# ADR-0019: Receipts from the fiscal QR code

- **Status:** Accepted
- **Date:** 2026-12-16
- **Related:** [ADR-0018](0018-automated-transactions.md)

## Context
Every invoice and receipt issued in Portugal carries a QR code whose content the Tax Authority
specifies ([Especificações Técnicas do Código QR](https://info.portaldasfinancas.gov.pt/pt/apoio_contribuinte/Novas_regras_faturacao/Documents/Especificacoes_Tecnicas_Codigo_QR.pdf)):
fields such as `A:500000000*B:123456789*…*O:12.50`, separated by `*`, each a letter and a value.
It holds what a transaction needs (who sold, when, how much) and things the app must not keep,
above all the **buyer's tax ID** (field B), which identifies the person. M3 turns a scanned code
into a prefilled transaction (#138 to #140), and this ADR says what is read, what is refused and
what is kept.

## Decision

### The fields read, and how each is checked
| Field | Meaning | Check |
|---|---|---|
| A | Merchant's tax ID | Nine digits with a valid check digit (mod 11, as every Portuguese tax ID) |
| D | Document type | One of those below, else refused |
| E | Document status | `N` (normal) only |
| F | Date | `YYYYMMDD`, a real day |
| G | Document id (`FT A/123`) | Present, at most the specification's length |
| H | ATCUD | Kept as text |
| N | Total tax | An amount |
| O | Total, tax included | An amount above zero |

- Amounts are read from their text (`12.50`) straight into minor units, with no `double`, `float`
  or `BigDecimal`. More than two decimals, a sign or anything but digits and one point is refused.
- The order of the fields does not matter. Every other field (the tax bases by rate and region,
  stamp duty, withholding, the hash characters, the certificate, free text) is ignored and never
  kept.
- The parser is pure code in `invoices` (#138). A text that is not a receipt is refused with the
  parser's own stable code, and nothing else is ever thrown.

### Which documents become what
- Invoices (`FT`), simplified invoices (`FS`) and invoice-receipts (`FR`) become an **expense** of
  the total.
- Credit notes (`NC`) become an **income** of the total, in the person's Refunds category by
  default: money that came back.
- Any other document (a debit note, a receipt `RC` for an invoice that already was one, a transport
  document, a quote) is refused, and so is a document whose status is not `N`, such as a cancelled
  one (`A`): recording it would count a purchase twice or one that never happened.

### The buyer's tax ID never leaves the phone
- The browser removes fields B and C (the buyer's tax ID and country) from the text **before
  sending** it. The server's parser drops them again, for a client that did not, without putting
  them in any field, `toString` or error message.
- The QR text itself is never stored, logged or added to a trace, on the server or by the app:
  only the fields of the table above are kept, once checked. Request bodies are not logged, and a
  refusal names the field, not its value.
- The camera's frames are read in the browser (`BarcodeDetector`, or `@zxing/browser` where there is
  none) and never uploaded; neither is a photo picked instead.
- Test samples are invented: tax IDs with a valid check digit, dates and amounts. A real receipt's
  code goes only in `local/` (CLAUDE.md).

### From a code to a transaction
- `POST /v1/invoices/parse` reads the text and returns a draft: date, total, tax, expense or income,
  the merchant's tax ID and the document id, plus what the person told the app about that merchant
  before and whether the receipt is already recorded. It writes nothing.
- `POST /v1/invoices` reads the text **again** rather than trusting a draft, records the transaction
  through `personal` with the receipt as its origin (ADR-0018), and stores the receipt (merchant tax
  ID, document type and id, ATCUD, date, total tax and total) in `invoices`' own table with the
  entry's id, in one transaction. The person picks the account, the category and the description,
  and may change the amount and the date (a receipt paid partly in cash): the receipt keeps what
  the code said, the transaction what the person saved. It requires `Idempotency-Key`.
- `GET /v1/invoices/{id}` returns a receipt for the transaction's detail.
- The currency is always EUR: the code is Portuguese, and so is the personal ledger's currency
  until M4.

### Merchant memory, per person
- When a person saves a receipt, `invoices` remembers for them the merchant's tax ID with the name
  (the description) and the category they chose (`merchants`, keyed by person and tax ID). The next
  draft from that merchant comes with both; without them, the draft's description is the tax ID.
- It is never shared between people: one person's name for a shop is theirs, and a shared list
  would tell one person where another shops. No outside registry is asked for a merchant's name:
  there is no free one, and the app would send it the tax IDs of the shops a person visits.

### Duplicates
- A receipt is already recorded when the same person has a receipt with the **same merchant tax ID
  and document id** whose transaction, edited or not, is still in effect (`personal` answers that
  from the origins, ADR-0018). Field G identifies a document within its issuer, so the pair is unique;
  the ATCUD is not used because documents from before 2023 may lack it.
- The draft says so, with a link to the transaction, and `POST /v1/invoices` refuses it with a stable
  code. Once that transaction is reversed, the receipt can be recorded again: the person undid it.
- Because of that, it is not a unique constraint. The check and the insert take a transaction-scoped
  advisory lock on the person, the tax ID and the document id, so two saves of the same receipt at
  once cannot both pass.
- Only the person's own receipts count. Telling them that someone else recorded the same receipt
  would leak what another person bought.

## Consequences
- A receipt becomes a transaction in two taps, and the shops a person returns to fill themselves in.
- The app keeps a merchant's tax ID, which for a sole trader is a person's. It is part of the
  person's own records, shown only to them, and the privacy page says what is kept from a receipt.
- A document type the app refuses today (a debit note) can be added later with a rule of its own.
- Considered and rejected:
  - **Removing field B only on the server:** the buyer's tax ID would still cross the network and
    reach the server's request handling, where a stray log line could keep it.
  - **Keeping the whole QR text** to re-read it later: it carries field B and tax detail the app does
    not use.
  - **Reading the printed receipt with OCR, or uploading the photo:** slower, less exact, and the
    image holds more personal data (the buyer's tax ID, card digits).
  - **Fetching invoices from the Tax Authority's e-Fatura:** it needs the person's own credentials
    for the portal.
  - **A unique constraint on the merchant tax ID and document id:** a reversed receipt could never be
    recorded again.
