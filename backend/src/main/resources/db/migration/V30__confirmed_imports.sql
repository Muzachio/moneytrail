-- Confirming an import (#147, ADR-0021). The person's choices are stored in the request, and an
-- outbox listener records the rows and leaves the report.
ALTER TABLE imports
    ADD COLUMN status          text NOT NULL DEFAULT 'WAITING'
        CHECK (status IN ('WAITING', 'RECORDING', 'RECORDED', 'FAILED')),
    -- What each chosen row becomes: its line of the file with a category or another account. Never a
    -- description or an amount.
    ADD COLUMN choices         jsonb,
    -- The report: how many rows were recorded, skipped because an earlier import had recorded them,
    -- left out by the person, and refused because they could not be read.
    ADD COLUMN recorded        integer,
    ADD COLUMN imported_before integer,
    ADD COLUMN left_out        integer,
    ADD COLUMN unreadable      integer,
    -- The row personal refused, by its line, and the code: nothing was recorded.
    ADD COLUMN failed_line     integer,
    ADD COLUMN failure_code    text,
    -- The file goes in the transaction that records it, and only the report stays.
    ALTER COLUMN content DROP NOT NULL,
    ADD CONSTRAINT imports_file_until_recorded
        CHECK ((status = 'RECORDED') = (content IS NULL) AND (status <> 'RECORDED' OR mapping IS NULL)),
    ADD CONSTRAINT imports_choices_once_confirmed
        CHECK ((status IN ('RECORDING', 'FAILED')) = (choices IS NOT NULL)),
    ADD CONSTRAINT imports_report_once_recorded
        CHECK (num_nonnulls(recorded, imported_before, left_out, unreadable) =
               CASE WHEN status = 'RECORDED' THEN 4 ELSE 0 END),
    ADD CONSTRAINT imports_failure_when_failed
        CHECK (num_nonnulls(failed_line, failure_code) = CASE WHEN status = 'FAILED' THEN 2 ELSE 0 END);

-- Deleting an import checks that no row refers to it.
CREATE INDEX imported_rows_import_id_idx ON imported_rows (import_id);
