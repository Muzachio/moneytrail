-- What another module recorded a personal transaction from (#137, ADR-0018). The table belongs to
-- `personal`, like group_mirror_entries: only `ledger` writes journal_entries, and a ledger knows
-- nothing of receipts, recurring rules or imports.

-- One row per entry recorded from a source, and one more for each correction of it, written in the
-- transaction that posts the entry. Reversals have none: they are not transactions.
CREATE TABLE transaction_origins (
    entry_id  uuid PRIMARY KEY REFERENCES journal_entries (id),
    kind      text NOT NULL CHECK (kind IN ('RECEIPT', 'RECURRING_RULE', 'IMPORT')),
    -- The receipt's, the rule's or the import's id. Not a foreign key: those tables belong to the
    -- modules that record through `personal`, which `personal` does not depend on.
    source_id uuid NOT NULL
);
