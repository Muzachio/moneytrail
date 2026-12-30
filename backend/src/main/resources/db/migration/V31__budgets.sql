-- Monthly budgets per expense category, and the alerts already handled (#144, ADR-0020). Both tables
-- belong to `budgets`. What was spent is not here: it is read from the ledger, through `reports`.

-- One row per change, not one per budget: the limit of a month is the one of the latest row that
-- starts on or before it, so a change leaves the months before it as they were. A second change in
-- the same month replaces that month's row.
CREATE TABLE budgets (
    user_id     uuid   NOT NULL REFERENCES users (id),
    -- An expense category of the person's ledger, which budgets checks before writing.
    category_id uuid   NOT NULL REFERENCES accounts (id),
    -- The first day of the first month it applies to.
    from_month  date   NOT NULL CHECK (extract(day FROM from_month) = 1),
    -- In the category's currency. Null: the budget was removed, so there is no limit from this month on.
    limit_minor bigint CHECK (limit_minor > 0),
    PRIMARY KEY (user_id, category_id, from_month)
);

-- One row per threshold reached, written in the transaction that asks for its notification, whether
-- or not the person has a device to send it to. The primary key is what makes each alert come once:
-- an event delivered again, or two at the same time, finds the row and sends nothing.
CREATE TABLE budget_alerts (
    user_id     uuid        NOT NULL REFERENCES users (id),
    category_id uuid        NOT NULL REFERENCES accounts (id),
    month       date        NOT NULL CHECK (extract(day FROM month) = 1),
    -- Percent of the limit.
    threshold   smallint    NOT NULL CHECK (threshold IN (80, 100)),
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, category_id, month, threshold)
);
