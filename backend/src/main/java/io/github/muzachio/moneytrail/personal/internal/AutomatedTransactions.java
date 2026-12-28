package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.personal.NewTransaction;
import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import io.github.muzachio.moneytrail.personal.TransactionsRefusedException;
import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transactions other modules record (ADR-0018), through the same {@link Transactions#record} as
 * {@code POST /v1/transactions}: the same {@link Movement}, the same checks and the same exceptions.
 *
 * <p>{@code MANDATORY}: the caller writes its own row in the same database transaction, so neither
 * ever exists without the other. Run on its own, the entry would commit before the caller's row.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class AutomatedTransactions implements PersonalTransactions {

    private final Transactions transactions;

    AutomatedTransactions(Transactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public UUID record(UUID userId, NewTransaction transaction, TransactionOrigin origin) {
        return transactions.record(userId, toMovement(transaction), origin).id();
    }

    @Override
    public List<UUID> recordAll(UUID userId, List<NewTransaction> all, TransactionOrigin origin) {
        List<Movement> movements = new ArrayList<>(all.size());
        for (NewTransaction transaction : all) {
            try {
                movements.add(toMovement(transaction));
            } catch (DomainException refusal) {
                throw new TransactionsRefusedException(movements.size(), refusal);
            }
        }
        return transactions.recordAll(userId, movements, origin);
    }

    @Override
    public void check(UUID userId, NewTransaction transaction, Set<UUID> mayBeArchived) {
        transactions.check(userId, toMovement(transaction), mayBeArchived);
    }

    @Override
    public void checkAccount(UUID userId, UUID accountId) {
        transactions.checkAccount(userId, accountId);
    }

    @Override
    public Map<UUID, UUID> inEffect(UUID userId, TransactionOrigin.Kind kind, Collection<UUID> sourceIds) {
        return transactions.inEffect(userId, kind, sourceIds);
    }

    /** Built here, inside the transaction: a movement refuses an amount at or below zero, or no description. */
    private static Movement toMovement(NewTransaction transaction) {
        return switch (transaction) {
            case NewTransaction.Expense expense ->
                new Movement.Expense(
                        expense.categoryId(),
                        expense.accountId(),
                        expense.amount(),
                        expense.occurredOn(),
                        expense.description());
            case NewTransaction.Income income ->
                new Movement.Income(
                        income.categoryId(),
                        income.accountId(),
                        income.amount(),
                        income.occurredOn(),
                        income.description());
            case NewTransaction.Transfer transfer ->
                new Movement.Transfer(
                        transfer.fromAccountId(),
                        transfer.toAccountId(),
                        transfer.amount(),
                        transfer.occurredOn(),
                        transfer.description());
        };
    }
}
