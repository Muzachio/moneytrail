package io.github.muzachio.moneytrail.personal;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the modules that show a user's personal ledger, such as {@code reports}, or prefill a
 * transaction for it, such as {@code invoices}, or compare a file with it, such as {@code imports},
 * or limit what its categories take, such as {@code budgets}, may read about it.
 * Nothing here writes: unlike the personal endpoints, it never opens a missing ledger, so a user who
 * has none yet (a session from before #42) simply has nothing in it.
 */
public interface PersonalLedgerQueries {

    /** The id of the user's personal ledger, if they have one. */
    Optional<UUID> ledgerOf(UUID userId);

    /** The currency of every amount in a personal ledger: the only one until multi-currency accounts (M4). */
    Currency currency();

    /**
     * The label of every category of a personal ledger, archived ones included, by id: the same
     * {@code key} and {@code name} that the categories endpoint sends.
     */
    Map<UUID, CategoryLabel> categoryLabels(UUID ledgerId);

    /**
     * What a category of a personal ledger is called, archived or not, for a text the backend writes
     * itself, such as a notification: the app translates a {@link CategoryLabel} on its own.
     */
    Optional<TranslatedName> categoryName(UUID ledgerId, UUID categoryId);

    /**
     * What each of the user's accounts in a personal ledger is for, archived ones included, by id.
     * Categories and the opening balances account are not the user's accounts and are not here.
     */
    Map<UUID, AccountUse> accountUses(UUID ledgerId);

    /**
     * The categories of a personal ledger that a new transaction may use, by id, with the type of
     * transaction each one takes: {@link TransactionType#EXPENSE} or {@link TransactionType#INCOME}.
     * Archived categories are left out.
     */
    Map<UUID, TransactionType> activeCategories(UUID ledgerId);

    /** What the categories a new transaction may use are called, to find one by its name in a file. */
    CategoryNames activeCategoryNames(UUID ledgerId);

    /**
     * What each transaction in effect on these days, both included, moved in one of the ledger's
     * accounts, newest first: transfers and a group's shares too, an opening balance never. An id
     * that is not an account of this ledger moved nothing.
     */
    List<AccountMovement> movements(UUID ledgerId, UUID accountId, LocalDate from, LocalDate to);

    /**
     * The ledger's Refunds category, one of the defaults, whatever the person calls it now and
     * whether it is archived or not: where money that came back goes unless they choose otherwise.
     */
    Optional<UUID> refundsCategory(UUID ledgerId);
}
