# ADR-0018: Automated transactions: recorded through `personal`, with an origin and events

- **Status:** Accepted
- **Date:** 2026-12-16
- **Related:** [ADR-0002](0002-modular-monolith.md), [ADR-0005](0005-events-and-outbox.md),
  [ADR-0014](0014-activity-feed-through-the-outbox.md),
  [ADR-0015](0015-group-shares-in-the-personal-ledger.md)

## Context
M3 records transactions that the person does not type into the transaction dialog: a scanned
receipt (`invoices`, [ADR-0019](0019-receipts-from-the-fiscal-qr-code.md)), a rent or a salary
repeated every month (`recurring`, below) and the rows of a bank statement (`imports`,
[ADR-0021](0021-csv-imports.md)). Budgets ([ADR-0020](0020-budgets-and-alerts.md)) must know when
a category's spending changes, whoever recorded it.

Until now only `personal` records personal transactions: its endpoints, and its own listener for
the shares of groups (ADR-0015). The checks a transaction must pass (an amount above zero, accounts
and categories of the person's ledger, the right kind of category, nothing archived, never a group's
account) live in `personal.internal`, and nothing is published when a transaction is recorded,
edited or reversed. The M3 issues build on the answers below, so they are written down before the
code.

## Decision

### One public API in `personal` records them
- `personal`'s root package gains an interface that records an expense, an income or a transfer for
  a person, with an **origin**: a receipt, a recurring rule or an import, and its id. It runs the
  same checks as `POST /v1/transactions` and refuses with the same stable codes
  (`account_not_found`, `category_archived`, `account_from_group`, …), which the calling module's
  endpoint answers as the personal one would. It returns the new transaction's id.
- It joins the caller's transaction and refuses to run outside one
  (`@Transactional(propagation = MANDATORY)`). The automation module records through it and writes
  its own row (the receipt, the rule's occurrence, the import's row) in that same transaction, with
  the entry id it got back, so neither ever exists without the other.
- A refusal is an exception, so it marks the transaction it crosses for rollback, and nothing can
  be written in it afterwards. A caller that must keep something after a refusal (the recurring job
  pausing a rule, an import marked failed) records in a transaction of its own (`REQUIRES_NEW` or a
  `TransactionTemplate`), lets that one roll back, and writes the outcome in another. An endpoint
  such as `POST /v1/invoices` needs nothing more: its request fails and answers the code.
- `invoices`, `recurring` and `imports` depend on `personal`; `personal` depends on none of them.
  They never call `LedgerService` themselves: they would have to repeat every check, and `personal`
  would not read their entries back as transactions.

### The origin is `personal`'s
- `personal` keeps the origin in a table of its own (`transaction_origins`: the entry, the kind and
  the source's id), not in `journal_entries`: only `ledger` writes those, and a ledger knows nothing
  of receipts. The `merchant_tax_id` column the first design gave `journal_entries` is dropped from
  the plan for the same reason; the receipt keeps it ([ADR-0019](0019-receipts-from-the-fiscal-qr-code.md)).
- `GET /v1/transactions` and `GET /v1/transactions/{id}` return the origin, so the app can mark a
  transaction from a receipt, a rule or an import and link to it.
- An automated transaction is an ordinary transaction: the person edits and reverses it through the
  personal endpoints, unlike a group's share. An edit's correction keeps the origin, so the receipt
  still belongs to the transaction after its amount was fixed.
- The same API answers whether a source's transaction is still in effect, from the origins and the
  entries in effect: a receipt is a duplicate only while it is (ADR-0019).

### Events for every change
- `personal` publishes `TransactionRecorded` and `TransactionReversed`, part of its public API, in
  the transaction that makes the change, so they go through the outbox (ADR-0005, ADR-0014):
  - a new transaction, from the dialog or automated: one `TransactionRecorded`;
  - an edit, and a change of a share's paying account: `TransactionReversed` for the version
    replaced, `TransactionRecorded` for the correction;
  - a reversal: `TransactionReversed`;
  - each entry of a group's mirror (ADR-0015) the same way: a share is spending in the person's own
    category, so budgets must see it, and `groups`' events do not know that category.
- An event carries the person, the transaction's id, the type, the category (none for a transfer),
  the amount and the date. It carries **no description**: the outbox keeps a copy of the event in
  `event_publication`, and a listener that needs more reads it from the ledger. The opening balance
  of an account or of a mirror is not a transaction and publishes nothing.
- `TransactionReversed` says what was taken back, so a listener knows which category and month
  changed, even when the correction moved the transaction to another month or category.

### Recurring rules
- A new `recurring` module keeps each rule: an expense, income or transfer (amount, accounts or
  category, description), repeated weekly, monthly on a day or yearly, from a start date until an
  optional end date. Days are Europe/Lisbon days, like the rest of the API. A monthly rule on the
  29th to 31st falls on the last day of a shorter month, and a yearly one on 29 February falls on
  the 28th in other years. Plain columns, not an RRULE: three frequencies need no library, and the
  database can check them.
- A rule records **every occurrence from its start date**. Those already due when it is created are
  recorded by that request, so `POST /v1/recurring-rules` requires `Idempotency-Key`; the daily job
  records the rest on their day, and catches up the days it missed while the app was down.
- Each occurrence is recorded once: `recurring_occurrences` is unique on the rule and the date, and
  its row is written in the transaction that records the entry. The job takes one rule per
  transaction, so one that fails does not stop the others, and running it twice records nothing
  twice.
- A change applies to the occurrences still to come. Occurrences already recorded are ordinary
  transactions; reversing one does not bring it back. Pausing skips the days until it is resumed,
  which records from that day on: a pause that ended in a burst of transactions would surprise the
  person.
- An occurrence that can no longer be recorded (its account or category was archived) pauses the
  rule with that reason instead of failing every night, in a transaction after the refused one
  (above); the app shows why.

### Scheduled work at 03:00 UTC
The recurring job and the deletion of old import files (ADR-0021) run every day at 03:00 UTC with
ShedLock, in the process that runs the jobs (`moneytrail.jobs.enabled`), in the same minute as the
idempotency-key cleanup. Spring Session's cleanup already wakes Neon at the top of every hour, so
none of them wakes it on its own (ADR-0014). 03:00 UTC is 03:00 or 04:00 in Lisbon, so the job
records the day that has just begun.

## Consequences
- A transaction recorded by any path is checked by the same code and announced by the same two
  events. Budgets, and later notifications or webhooks, listen to them without `personal` knowing
  they exist.
- Every write path of `personal` must publish. `@ApplicationModuleTest` with the `Scenario` API
  covers each one (#137), so a new path that forgets fails a test once it is added there.
- `event_publication` gets one or two rows for every transaction, deleted once delivered. A
  confirmed import of 5,000 rows adds 5,000 publications in one transaction.
- Considered and rejected:
  - **The automation modules post to `LedgerService` directly:** each would repeat `personal`'s
    checks, and the transaction list would not know what their entries are.
  - **`personal` listens to events of the automation modules** (a receipt scanned, an occurrence
    due) and records later: the request could not answer a refusal (an archived account), and a
    receipt could exist without its transaction.
  - **One module for all of it:** `personal` would grow receipts, rules and files, three concerns
    that change for different reasons.
  - **`personal` calls `budgets`:** a cycle (`budgets` reads `personal`'s categories), and a failed
    email would fail the transaction.
  - **An `ExpenseRecorded` event only:** budgets needs reversals too, and a pair that covers every
    type serves the listeners still to come.
