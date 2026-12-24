package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.personal.NewTransaction;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.TypedText;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a rule records on each of its days: personal's {@link NewTransaction} without the day, one
 * record per type, so a rule cannot hold the properties of another type. The description is kept
 * as personal records it, without the blanks at its ends; personal checks the rest.
 */
sealed interface RepeatedTransaction {

    TransactionType type();

    Money amount();

    String description();

    /** The accounts and categories it names, each once, even one a client sent twice. */
    Set<UUID> accounts();

    /** What personal records for the occurrence on {@code day}. */
    NewTransaction on(LocalDate day);

    /**
     * The same transaction with what {@code change} sends. The properties of another type are refused
     * rather than ignored, as they most likely mean the client took the rule for another one.
     */
    default RepeatedTransaction with(RuleChange change) {
        Money amount = or(change.amount(), amount());
        String description = or(change.description(), description());
        return switch (this) {
            case Expense expense -> {
                requireNoTransferProperties(change);
                yield new Expense(
                        or(change.categoryId(), expense.categoryId()),
                        or(change.accountId(), expense.accountId()),
                        amount,
                        description);
            }
            case Income income -> {
                requireNoTransferProperties(change);
                yield new Income(
                        or(change.categoryId(), income.categoryId()),
                        or(change.accountId(), income.accountId()),
                        amount,
                        description);
            }
            case Transfer transfer -> {
                if (change.categoryId() != null || change.accountId() != null) {
                    throw RecurringRuleException.badRequest(
                            "A transfer rule takes fromAccountId and toAccountId, not categoryId or accountId.");
                }
                yield new Transfer(
                        or(change.fromAccountId(), transfer.fromAccountId()),
                        or(change.toAccountId(), transfer.toAccountId()),
                        amount,
                        description);
            }
        };
    }

    /**
     * What {@code POST /v1/recurring-rules} sends. The schema cannot say which properties each type
     * takes, so this does, as {@code POST /v1/transactions} does.
     */
    static RepeatedTransaction of(
            TransactionType type,
            Money amount,
            String description,
            @Nullable UUID categoryId,
            @Nullable UUID accountId,
            @Nullable UUID fromAccountId,
            @Nullable UUID toAccountId) {
        return switch (type) {
            case EXPENSE, INCOME -> {
                if (fromAccountId != null || toAccountId != null) {
                    throw RecurringRuleException.badRequest(
                            "An expense or an income takes categoryId and accountId, not fromAccountId or toAccountId.");
                }
                if (categoryId == null || accountId == null) {
                    throw RecurringRuleException.badRequest(
                            "An expense or an income needs a categoryId and an accountId.");
                }
                yield type == TransactionType.EXPENSE
                        ? new Expense(categoryId, accountId, amount, description)
                        : new Income(categoryId, accountId, amount, description);
            }
            case TRANSFER -> {
                if (categoryId != null || accountId != null) {
                    throw RecurringRuleException.badRequest(
                            "A transfer takes fromAccountId and toAccountId, not categoryId or accountId.");
                }
                if (fromAccountId == null || toAccountId == null) {
                    throw RecurringRuleException.badRequest("A transfer needs a fromAccountId and a toAccountId.");
                }
                yield new Transfer(fromAccountId, toAccountId, amount, description);
            }
        };
    }

    record Expense(UUID categoryId, UUID accountId, Money amount, String description) implements RepeatedTransaction {

        public Expense {
            description = TypedText.strip(description);
        }

        @Override
        public TransactionType type() {
            return TransactionType.EXPENSE;
        }

        @Override
        public Set<UUID> accounts() {
            return Set.copyOf(List.of(categoryId, accountId));
        }

        @Override
        public NewTransaction on(LocalDate day) {
            return new NewTransaction.Expense(categoryId, accountId, amount, day, description);
        }
    }

    record Income(UUID categoryId, UUID accountId, Money amount, String description) implements RepeatedTransaction {

        public Income {
            description = TypedText.strip(description);
        }

        @Override
        public TransactionType type() {
            return TransactionType.INCOME;
        }

        @Override
        public Set<UUID> accounts() {
            return Set.copyOf(List.of(categoryId, accountId));
        }

        @Override
        public NewTransaction on(LocalDate day) {
            return new NewTransaction.Income(categoryId, accountId, amount, day, description);
        }
    }

    /** Personal refuses one between an account and itself, so the two ids may be equal here. */
    record Transfer(UUID fromAccountId, UUID toAccountId, Money amount, String description)
            implements RepeatedTransaction {

        public Transfer {
            description = TypedText.strip(description);
        }

        @Override
        public TransactionType type() {
            return TransactionType.TRANSFER;
        }

        @Override
        public Set<UUID> accounts() {
            return Set.copyOf(List.of(fromAccountId, toAccountId));
        }

        @Override
        public NewTransaction on(LocalDate day) {
            return new NewTransaction.Transfer(fromAccountId, toAccountId, amount, day, description);
        }
    }

    private static void requireNoTransferProperties(RuleChange change) {
        if (change.fromAccountId() != null || change.toAccountId() != null) {
            throw RecurringRuleException.badRequest(
                    "An expense or an income rule takes categoryId and accountId, not fromAccountId or toAccountId.");
        }
    }

    private static <T> T or(@Nullable T changed, T kept) {
        return changed != null ? changed : kept;
    }
}
