# ADR-0017: A group's spending report reads the groups module's tables too

- **Status:** Accepted
- **Date:** 2026-12-01
- **Refines:** [ADR-0011](0011-reports-read-the-ledger-tables.md), where `reports` reads the
  ledger's tables
- **Related:** [ADR-0012](0012-groups-on-the-ledger.md),
  [ADR-0016](0016-group-expense-categories.md)

## Context
#133 asks where a group's money went: how much a couple spent on rent and groceries this month, or
a trip on culture and food, and the signed-in member's part of each. The sums need three things that
live in two modules:

- the group's entries in effect and their days, in the ledger's tables (`journal_entries`), which
  only `ledger` writes;
- what each entry is: an expense has a split (`expense_splits`) and a category
  (`expense_categories`, with the group's own categories in `group_categories`), which only `groups`
  writes; a payment between members has neither;
- each member's share, which is the split's.

ADR-0011 made `reports` the ledger's read side: one SQL query per report, so `ledger` does not grow
a method for every screen that shows a sum. The same argument holds for `groups`.

## Decision
- The report lives in `reports` (`GroupSpendingReports`, with its query in `GroupExpenseSums`), next
  to the personal ones, and its endpoint is tagged `reports` in the API although its path is under
  the group's.
- It is one query over `journal_entries`, `expense_splits`, `expense_categories` and
  `group_categories`. It sums the **splits**, not the postings: the shares of a split always add up
  to the expense (CLAUDE.md), each member's own rows are their part, and a payment has no split, so
  it adds nothing without a special case. An entry that was reversed is left out, and a reversal has
  no split, so an edited expense counts only its correction.
- What only `groups` knows about the request comes through its public API:
  `GroupMembership.ledger(groupId, userId)` returns the group's ledger and currency for a member now,
  and throws the same `404 group_not_found` as every group endpoint for anyone else. The ledger's id
  never comes from the request.
- A group's own category shows with its name and icon now, as an expense shows it (ADR-0016).
- `month` picks one calendar month; without it the report covers the whole group. By month, it lists
  every month from the first to the last one with an expense, zeros between, at most the latest 24,
  the same limit as a person's report.

## Consequences
- `groups`' expense tables are now a contract with `reports` too, as the ledger's are since ADR-0011.
  A migration that changes them must keep this query working; `GroupSpendingApiTests` runs it against
  the real schema, so a break fails the build.
- Spring Modulith sees `reports` depend on `groups` for `GroupMembership`, but not that it reads
  `groups`' tables. This ADR and `GroupExpenseSums` say so instead. `groups` does not depend on
  `reports`, so there is no cycle.
- Considered and rejected:
  - **The query in `groups`:** `groups` would read the ledger's tables, which only `reports` does,
    and the module would grow the read side of every screen that shows its sums.
  - **Summing the postings:** a payment also posts to members' accounts, so telling expenses from
    payments would need the split or category tables anyway, and a payer who is also in the split
    has two postings on one account (ADR-0012).
  - **A table of sums per category, kept up to date by the expense events:** a second copy of the
    numbers that can drift. The query reads one group's entries, which stays small.
