-- Receipts read from the fiscal QR code, and each person's memory of their merchants (#139,
-- ADR-0019). Both tables belong to `invoices`; the transaction a receipt became is `personal`'s,
-- recorded through its public API with the receipt as its origin (ADR-0018).

-- What a receipt's QR code said, once checked: never the code's text, and never the buyer's tax ID
-- or country (fields B and C), which the parser drops. Written in the transaction that records its
-- entry, so neither exists without the other.
CREATE TABLE receipts (
    -- No default: the application takes a UUIDv7 first, because the entry's origin names it before
    -- this row is written.
    id              uuid        PRIMARY KEY,
    user_id         uuid        NOT NULL REFERENCES users (id),
    -- The transaction as first recorded; an edit's correction keeps the origin (transaction_origins).
    entry_id        uuid        NOT NULL UNIQUE REFERENCES journal_entries (id),
    merchant_tax_id char(9)     NOT NULL CHECK (merchant_tax_id ~ '^[0-9]{9}$'),
    document_type   text        NOT NULL CHECK (document_type IN ('FT', 'FS', 'FR', 'NC')),
    -- Field G identifies the document within its merchant; H is the ATCUD. The lengths are the
    -- specification's, which the parser checks too.
    document_id     text        NOT NULL CHECK (length(document_id) BETWEEN 1 AND 60),
    atcud           text        NOT NULL CHECK (length(atcud) BETWEEN 1 AND 70),
    issued_on       date        NOT NULL,
    -- EUR minor units: the code is Portuguese, and so is the personal ledger's currency until M4.
    tax_minor       bigint      NOT NULL CHECK (tax_minor >= 0),
    total_minor     bigint      NOT NULL CHECK (total_minor > 0),
    created_at      timestamptz NOT NULL DEFAULT now()
);

-- A receipt is recorded already while one of the person's receipts with the same merchant tax ID
-- and document id has a transaction in effect. Not unique: once that transaction is reversed the
-- receipt may be recorded again, so the check runs under an advisory lock instead (ADR-0019).
CREATE INDEX receipts_document_idx ON receipts (user_id, merchant_tax_id, document_id);

-- One row per person and merchant: the name (the description) they last saved one of its receipts
-- with, and the category of their last invoice from it. Never shared between people.
CREATE TABLE merchants (
    user_id     uuid        NOT NULL REFERENCES users (id),
    tax_id      char(9)     NOT NULL CHECK (tax_id ~ '^[0-9]{9}$'),
    name        text        NOT NULL,
    -- Null until an invoice is saved: a credit note's category (Refunds, usually) says nothing about
    -- what the shop sells, so it is not remembered.
    category_id uuid        REFERENCES accounts (id),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, tax_id)
);

-- `personal` answers whether a receipt's transaction is still in effect from its origins (ADR-0018):
-- by the source's id, which #137 did not need yet.
CREATE INDEX transaction_origins_source_id_idx ON transaction_origins (source_id);
