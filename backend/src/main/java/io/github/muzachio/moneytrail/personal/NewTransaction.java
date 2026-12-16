package io.github.muzachio.moneytrail.personal;

import io.github.muzachio.moneytrail.shared.Money;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An expense, an income or a transfer that another module records for a person through {@link
 * PersonalTransactions}: what {@code POST /v1/transactions} takes, as one record per type, so a
 * caller cannot send the properties of another type. The ids are the person's accounts and
 * categories, and the amount is above zero.
 */
public sealed interface NewTransaction {

    Money amount();

    LocalDate occurredOn();

    String description();

    /** Money spent from {@code accountId}, in an expense category. */
    record Expense(UUID categoryId, UUID accountId, Money amount, LocalDate occurredOn, String description)
            implements NewTransaction {}

    /** Money received in {@code accountId}, in an income category. */
    record Income(UUID categoryId, UUID accountId, Money amount, LocalDate occurredOn, String description)
            implements NewTransaction {}

    /** Money moved between two of the person's accounts. */
    record Transfer(UUID fromAccountId, UUID toAccountId, Money amount, LocalDate occurredOn, String description)
            implements NewTransaction {}
}
