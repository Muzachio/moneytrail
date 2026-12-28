-- Bank statements imported from CSV (#147, ADR-0021). These tables belong to `imports`; the
-- transactions a statement becomes are `personal`'s, recorded through its public API with the import
-- as their origin.

-- A file waiting for its person: read into one account, reviewed, then confirmed or discarded. The row
-- goes with the file, when it is discarded or after 7 days (the daily job at 03:00 UTC). The file's
-- name is never sent, since it often holds the account holder's.
CREATE TABLE imports (
    id         uuid        PRIMARY KEY DEFAULT uuidv7(),
    user_id    uuid        NOT NULL REFERENCES users (id),
    account_id uuid        NOT NULL REFERENCES accounts (id),
    -- The bytes as uploaded. The encoding, the separator and the rows are read from them each time.
    content    bytea       NOT NULL CHECK (octet_length(content) <= 1048576),
    -- Which columns hold the date, the description, the amount and the category, and how dates and
    -- amounts are written. Null until the person says so.
    mapping    jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- The mapping an account last used for a file with the same column names, so the same bank's next
-- file comes already mapped. The hash is a SHA-256 of the names.
CREATE TABLE import_mappings (
    account_id  uuid  NOT NULL REFERENCES accounts (id),
    header_hash bytea NOT NULL CHECK (octet_length(header_hash) = 32),
    mapping     jsonb NOT NULL,
    PRIMARY KEY (account_id, header_hash)
);

-- What stays of each recorded row, to skip it when a later file holds it again: a SHA-256 of its day,
-- amount and description, and of its place among identical rows of its file, never the row. The primary
-- key makes recording a row twice impossible. It stays when the transaction is reversed, so importing
-- the statement again does not undo that.
CREATE TABLE imported_rows (
    account_id uuid  NOT NULL REFERENCES accounts (id),
    row_hash   bytea NOT NULL CHECK (octet_length(row_hash) = 32),
    import_id  uuid  NOT NULL REFERENCES imports (id),
    -- The transaction as first recorded; an edit's correction keeps the origin (transaction_origins).
    entry_id   uuid  NOT NULL UNIQUE REFERENCES journal_entries (id),
    PRIMARY KEY (account_id, row_hash)
);

-- The category each person last chose for a description, by a SHA-256 of the description: what the next
-- statement suggests for it.
CREATE TABLE import_categories (
    user_id          uuid  NOT NULL REFERENCES users (id),
    description_hash bytea NOT NULL CHECK (octet_length(description_hash) = 32),
    category_id      uuid  NOT NULL REFERENCES accounts (id),
    PRIMARY KEY (user_id, description_hash)
);
