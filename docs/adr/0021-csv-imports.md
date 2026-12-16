# ADR-0021: CSV imports

- **Status:** Accepted
- **Date:** 2026-12-16
- **Related:** [ADR-0005](0005-events-and-outbox.md),
  [ADR-0014](0014-activity-feed-through-the-outbox.md),
  [ADR-0018](0018-automated-transactions.md)

## Context
Typing a month of card payments one by one is what makes people stop tracking. Banks let their
customers download a statement as CSV, or as a spreadsheet that saves as CSV, but no two agree on the encoding, the
separator, the decimal mark, the date format or whether money out is a negative amount or a column
of its own. A statement is also some of the most private data a person has. #147 and #148 bring
statements into an account; this ADR says how the file is read, kept and recorded.

## Decision

### One account per file, kept briefly
- A file goes into **one account**, chosen when it is uploaded: a bank's statement is one account's.
- Up to **1 MB and 5,000 rows**, refused above that before anything is read. A month of a busy
  account is a few hundred rows.
- The file is kept in Postgres, in `imports`' own table, only until it is imported or discarded,
  and **7 days at most**: the daily job at 03:00 UTC deletes what is older (ADR-0018). Its name is
  not kept, since it often holds the account holder's name. No object storage: it would be another
  service, with credentials, for files that live a few days.

### Read at once
- Uploading reads the file in the same request, because a 1 MB file takes milliseconds; posting
  thousands of entries is the slow part (below). The answer is the import with its header row, its
  columns and its first rows as they will be read.
- The reader works out the **encoding** (UTF-8, with or without a BOM, else Windows-1252), the
  **separator** (`;`, `,` or a tab: the one that gives every row the same number of columns), and
  guesses the **date format** and the **decimal separator** from the values; the person can change
  both.
- The **column mapping** says which columns hold the date, the description, the amount (one signed
  column and which sign is money out, or a debit and a credit column) and, optionally, the
  category. It is remembered per account and per header, so the same bank's next file comes already
  mapped.
- Amounts are read from text into minor units, as everywhere: thousands separators allowed, more
  than two decimals refused, never a `double`. A row that cannot be read (a bad date or amount) is
  refused and reported with its line, and does not stop the others.

### Rows, categories and duplicates
- Each row gets a type (money out is an expense, money in an income, either can be changed into a
  transfer to another of the person's accounts) and a suggested category: the category column
  matched by name in either language, else the category the person chose for the same description
  in an earlier import, kept by a hash of the description.
- **A row this account imported before is skipped.** `imports` keeps a SHA-256 of each recorded
  row (date, amount and description, normalised, plus its position among identical rows of the same
  file, so two equal coffees on one day are two rows), never the row itself. A row whose
  transaction was reversed stays skipped: importing the statement again does not undo the person's
  choice.
- **A row that looks like a transaction already in the account** (the same amount, at most 3 days
  apart, a transfer included) waits for the person: the review leaves it out by default, and they
  can put it back. That is the transaction they typed before the statement came.

### Confirmed asynchronously, all or nothing
- Confirming (`Idempotency-Key`) stores the person's choices for each row and publishes an event in
  that transaction; the request answers `202` at once. An outbox listener in `imports` records every
  chosen row through `personal`, with the import as its origin (ADR-0018), **in one transaction**:
  a statement is either in the account or not, never half of it.
- Each row is recorded once, even if the event comes twice: the listener does nothing for an import
  that is no longer waiting, and the rows' hashes are unique per account.
- A refusal from `personal` (an account or category archived since the review) rolls back every
  row and leaves the import failed with that row and the code, to be fixed and confirmed again.
  The refusal marks the transaction it is thrown in for rollback, so the rows are recorded in a
  transaction of their own (`REQUIRES_NEW`), which the listener lets roll back, and the failed
  state is written afterwards in the listener's transaction (ADR-0018). Only an unexpected error
  throws out of the listener, so the outbox resubmits it within the hour (ADR-0014).
- The import then shows its **report**: how many rows were recorded, skipped and refused. The file
  is deleted in the same transaction that records the rows, or when the import is discarded.

## Consequences
- A month's statement goes in with one review instead of hundreds of dialogs, and re-importing an
  overlapping statement adds only what is new.
- The longest transaction the app runs: up to 5,000 entries, their balances and their events in one
  commit, holding the account's balance row while it runs. The person's other transactions on that
  account wait for it; nobody else's do.
- Budgets see each imported row through `TransactionRecorded`, but only the month in progress sends
  an alert (ADR-0020), so importing past statements sends no email.
- The app's own export of an account (#146) imports back as the same transactions, which tests the
  reader against a format the project controls.
- Considered and rejected:
  - **Reading the file asynchronously (`202` on upload):** the mapping is needed at once and reading
    takes milliseconds; a job would only make the person wait for a poll.
  - **Recording row by row, each in its own transaction:** a failure halfway would leave part of a
    statement in the account, and the person would have to find which part.
  - **A unique constraint on the date, amount and description of a transaction:** two equal coffees
    on one day are two transactions.
  - **Keeping the rows to spot re-imports:** a hash does the same without keeping the statement.
  - **OFX, QIF or Excel files:** a spreadsheet saves as CSV, and other formats can come later behind
    the same review.
