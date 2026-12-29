# ADR-0020: Budgets and alerts

- **Status:** Accepted. How the alerts are sent, what they say and turning them off are superseded by
  [ADR-0022](0022-push-notifications.md)
- **Date:** 2026-12-16
- **Related:** [ADR-0011](0011-reports-read-the-ledger-tables.md),
  [ADR-0014](0014-activity-feed-through-the-outbox.md),
  [ADR-0018](0018-automated-transactions.md)

## Context
A person wants to say how much a category may take in a month (€300 for Food) and be told before
it runs out (#144, #145). That needs a limit that can change without rewriting the past, a number
for what was spent that agrees with the rest of the app, and a warning that arrives once, even
though events can be delivered twice, late or out of order. It is also the first email the app
sends (#143).

## Decision

### A monthly limit per expense category, from a month on
- A budget is a limit, in minor units, for one expense category of the person's ledger, **from a
  month on**. `budgets` keeps one row per change (`budgets`: person, category, first month, limit),
  and the limit of a month is the one of the latest row that starts on or before it.
- Setting or changing a budget (`PUT /v1/budgets/{categoryId}`) applies from the current month
  (Europe/Lisbon) on; a second change in the same month replaces that month's row. Removing it
  (`DELETE`) adds a row with no limit. Earlier months keep the limit they had, so a report of
  October never shows a budget that was only set in December, and an alert sent in October still
  agrees with October's limit.
- Only expense categories have budgets, and a person reaches only their own: another's category
  answers like one that does not exist.

### Spending is read from the ledger
- What a budget has taken is the category's spending in the calendar month, **the same sum as the
  spending report**: the postings to the category, where a reversal cancels its entry and a group's
  share counts as the person's spending (ADR-0015). `reports`, the ledger's read side (ADR-0011),
  gains a public query for it, which `budgets` calls; `budgets` reads no ledger table.
- It is never added up from events: a running total would drift with each duplicate, late or
  out-of-order delivery and each edit, and would need rebuilding from the ledger anyway.
- `GET /v1/budgets?month=` returns each budget in effect in the month, with what was spent and what
  is left (negative when it went over).

### Alerts at 80% and 100%
- An outbox listener in `budgets` takes `TransactionRecorded` and `TransactionReversed` (ADR-0018).
  For an event with an expense category that has a budget in its month, it reads that month's
  spending again and compares it with the limit in whole numbers (`spent × 100 ≥ limit × 80`), so a
  reversal, an edit or an expense delivered late all lead to the same answer.
- Each threshold alerts **at most once per budget, month and threshold**: `budget_alerts` has one
  row per person, category, month and threshold, inserted in the listener's transaction. A row
  already there means it was handled, so a repeated or late event sends nothing, and dropping below
  80% and back does not alert again.
- Only the month in progress alerts. A late expense or an imported statement of past months updates
  their budgets in the app but sends no email: nothing can be done about a month that is over, and
  an import of a year of statements would otherwise send dozens.

### Sent through Resend
Superseded by [ADR-0022](0022-push-notifications.md): push notifications, no email.

- The email goes through [Resend](https://resend.com)'s API (free plan: 3,000 emails a month, 100 a
  day), from a domain under `muzachio.dev` with SPF, DKIM and DMARC, and with open and click
  tracking off: the app has no third-party trackers (product.md). The sender lives in `shared` and,
  locally and in tests, is replaced by one that logs only that an email was sent.
- The listener sends while its transaction is open, with an `Idempotency-Key` made from the budget,
  the month and the threshold. A failed send throws, the transaction rolls back with the alert's
  row, and the outbox resubmits it within the hour (ADR-0014). If the send worked but the commit
  failed, the retry uses the same key and Resend, which remembers keys for 24 hours, does not send
  it again.
- The listener runs in the process that published the event, so in production the `api` sends the
  emails.

### What the email says, and turning it off
Superseded by [ADR-0022](0022-push-notifications.md), which keeps the text without an amount.

- It names the category, the month and the threshold ("Food reached 80% of its budget for
  December"), links to the app, and **never shows an amount**: an email sits in an inbox, a provider
  reads it and anyone can forward it.
- It is in the person's language: the app sends its language with the alert setting, and the email
  uses the last one it got (English until then). A known category's name is translated, a person's
  own name is as they typed it.
- The person can turn the emails off (`GET|PUT /v1/budget-alerts`). The alerts' rows are still
  written, so turning them on again does not send old ones. The progress is always in the app.
- The address comes from `identity` when the email is sent and is never logged, traced or stored by
  `budgets`.

## Consequences
- A budget's figure is always the report's figure, and an alert never comes twice for the same
  threshold of a month.
- Each transaction of a budgeted category costs one indexed sum when its event is delivered. An
  import of 5,000 rows costs 5,000 of them, after the import, and sends at most two emails per
  budget.
- The app now depends on Resend to send alerts. When it is down, alerts wait in the outbox and go out
  within the hour after it is back.
- `reports` gains its first caller from another module, and `budgets` depends on `personal`,
  `reports` and `identity`; none of them depends on `budgets`.
- Considered and rejected:
  - **One row per budget with an editable limit:** changing the limit would rewrite every past
    month.
  - **A daily job that checks every budget:** alerts a day late, and a query over every budget even
    when nothing changed.
  - **Push notifications:** a PWA on an iPhone gets them only once installed, and they need keys and
    subscriptions of their own. Email reaches everyone; push can come later on the same events.
  - **The amount in the email:** more useful at a glance, but the app keeps amounts to itself.
  - **Sending through a Gmail account over SMTP:** no domain authentication of its own, and limits
    and terms meant for a person, not an app.
