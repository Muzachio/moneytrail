-- Recurring rules and the occurrences they recorded (#141, ADR-0018). Both tables belong to
-- `recurring`; each occurrence's transaction is `personal`'s, recorded through its public API with
-- the rule as its origin.

-- What a rule records on each of its days, and when they fall: counted from starts_on, every week,
-- month or year (a 31st falls on a shorter month's last day), until ends_on if it has one. Plain
-- columns, not an RRULE: three frequencies need no library, and the database checks them.
CREATE TABLE recurring_rules (
    id            uuid        PRIMARY KEY DEFAULT uuidv7(),
    user_id       uuid        NOT NULL REFERENCES users (id),
    type          text        NOT NULL CHECK (type IN ('EXPENSE', 'INCOME', 'TRANSFER')),
    amount_minor  bigint      NOT NULL CHECK (amount_minor > 0),
    currency      char(3)     NOT NULL,
    -- The account an expense is paid from or an income received in, or the one a transfer leaves.
    -- Each in the amount's currency, as personal checks before anything is saved.
    account_id    uuid        NOT NULL,
    category_id   uuid,
    to_account_id uuid,
    description   text        NOT NULL CHECK (length(description) BETWEEN 1 AND 200),
    frequency     text        NOT NULL CHECK (frequency IN ('WEEKLY', 'MONTHLY', 'YEARLY')),
    starts_on     date        NOT NULL,
    ends_on       date        CHECK (ends_on >= starts_on),
    -- The day of the next occurrence to record. It only moves forward, past each occurrence recorded
    -- and past the days skipped while the rule was paused or had ended. Past ends_on, the rule has
    -- ended.
    next_on       date        NOT NULL CHECK (next_on >= starts_on),
    paused_at     timestamptz,
    -- Null when the user paused the rule. When the app did, because an occurrence was refused, the
    -- code personal refused it with, such as account_archived.
    paused_reason text        CHECK (paused_reason ~ '^[a-z][a-z_]*$'),
    -- Moves on every change, so the daily job pauses a rule only if nobody changed it since the
    -- refusal it saw.
    version       integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (account_id, currency) REFERENCES accounts (id, currency),
    FOREIGN KEY (category_id, currency) REFERENCES accounts (id, currency),
    FOREIGN KEY (to_account_id, currency) REFERENCES accounts (id, currency),
    -- An expense or an income has a category; a transfer has a second account instead.
    CHECK ((type = 'TRANSFER') = (to_account_id IS NOT NULL)),
    CHECK ((type = 'TRANSFER') = (category_id IS NULL)),
    CHECK (paused_reason IS NULL OR paused_at IS NOT NULL)
);

-- A person's rules, in the order they were made.
CREATE INDEX recurring_rules_user_id_idx ON recurring_rules (user_id, created_at);

-- The daily job's question: which rules that are not paused have an occurrence due.
CREATE INDEX recurring_rules_next_on_idx ON recurring_rules (next_on) WHERE paused_at IS NULL;

-- Each occurrence a rule recorded, written in the database transaction that records its entry, so
-- neither exists without the other. The primary key makes recording a rule's day twice impossible,
-- whoever tries it: the job run twice, or the job and a request at the same time. The row stays when
-- the transaction is reversed, so a reversed occurrence is never recorded again.
CREATE TABLE recurring_occurrences (
    rule_id   uuid NOT NULL REFERENCES recurring_rules (id),
    occurs_on date NOT NULL,
    -- The transaction as first recorded; an edit's correction keeps the origin (transaction_origins).
    entry_id  uuid NOT NULL UNIQUE REFERENCES journal_entries (id),
    PRIMARY KEY (rule_id, occurs_on)
);
