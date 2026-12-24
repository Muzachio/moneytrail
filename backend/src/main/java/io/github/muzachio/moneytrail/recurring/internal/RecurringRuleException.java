package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The codes are listed in api/openapi.yaml (RecurringRuleNotFound, BadRecurringRule,
 * RecurringRuleRefused). What personal refuses keeps personal's own exception and code.
 */
final class RecurringRuleException extends DomainException {

    private RecurringRuleException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for another user's rule, so that whether it exists is not revealed. */
    static RecurringRuleException notFound(UUID ruleId) {
        return new RecurringRuleException(
                HttpStatus.NOT_FOUND, "recurring_rule_not_found", "There is no recurring rule " + ruleId + ".");
    }

    static RecurringRuleException endsBeforeItStarts(LocalDate endsOn, LocalDate startsOn) {
        return invalidPeriod("The rule ends on " + endsOn + ", before it starts on " + startsOn + ".");
    }

    static RecurringRuleException startsTooEarly(LocalDate startsOn, LocalDate earliest) {
        return invalidPeriod("The rule starts on " + startsOn + ", before " + earliest + ", a year before today.");
    }

    /** What the rule recorded until today stays recorded, so it cannot end before it. */
    static RecurringRuleException endsBeforeToday(LocalDate endsOn, LocalDate today) {
        return invalidPeriod("The rule cannot end on " + endsOn + ", before today, " + today + ".");
    }

    // The same code as the schema rules' failures (api/openapi.yaml, BadRequest).
    static RecurringRuleException badRequest(String message) {
        return new RecurringRuleException(HttpStatus.BAD_REQUEST, "bad_request", message);
    }

    // The same code as personal's (TransactionRefused): the code passed the schema's pattern, three
    // capital letters, so it is safe in a message.
    static RecurringRuleException currencyMismatch(String currencyCode) {
        return new RecurringRuleException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "currency_mismatch",
                "The amount is in " + currencyCode + ", not in the currency of its accounts.");
    }

    // The code of the reports and the export for a period that does not fit.
    private static RecurringRuleException invalidPeriod(String message) {
        return new RecurringRuleException(HttpStatus.BAD_REQUEST, "invalid_period", message);
    }
}
