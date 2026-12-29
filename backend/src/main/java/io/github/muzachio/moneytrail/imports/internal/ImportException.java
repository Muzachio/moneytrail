package io.github.muzachio.moneytrail.imports.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The codes are listed in api/openapi.yaml (ImportNotFound, ImportFileTooLarge, ImportFileRefused,
 * ImportMappingRefused, ImportConfirmationRefused, ImportAlreadyConfirmed). No message repeats anything a file holds: messages may be logged.
 */
final class ImportException extends DomainException {

    private ImportException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for another user's import, so that whether it exists is not revealed. */
    static ImportException notFound(UUID importId) {
        return new ImportException(HttpStatus.NOT_FOUND, "import_not_found", "There is no import " + importId + ".");
    }

    static ImportException badRequest(String message) {
        return new ImportException(HttpStatus.BAD_REQUEST, "bad_request", message);
    }

    static ImportException fileTooLarge() {
        return new ImportException(
                HttpStatus.CONTENT_TOO_LARGE, "import_file_too_large", "A statement can have up to 1 MB.");
    }

    static ImportException fileUnreadable() {
        return refused(
                "import_file_unreadable",
                "The file is not a CSV file with columns split by semicolons, commas or tabs.");
    }

    static ImportException headerMissing() {
        return refused("import_header_missing", "The file has no row with the names of its columns.");
    }

    static ImportException fileEmpty() {
        return refused("import_file_empty", "The file has no rows under its column names.");
    }

    static ImportException tooManyRows(int most) {
        return refused("import_too_many_rows", "The file has more than " + most + " rows.");
    }

    static ImportException columnNotFound(int column, int columns) {
        return refused(
                "import_column_not_found",
                "The file has " + columns + " columns, numbered from 0, so there is no column " + column + ".");
    }

    /** Its rows are being recorded, or were: the choices can no longer change. */
    static ImportException alreadyConfirmed(UUID importId) {
        return new ImportException(
                HttpStatus.CONFLICT, "import_already_confirmed", "Import " + importId + " was already confirmed.");
    }

    static ImportException notMapped() {
        return refused("import_not_mapped", "Nothing says yet what the file's columns hold.");
    }

    static ImportException rowNotFound(int line) {
        return refused("import_row_not_found", "The file has no row on line " + line + " that can be recorded.");
    }

    private static ImportException refused(String code, String message) {
        return new ImportException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
