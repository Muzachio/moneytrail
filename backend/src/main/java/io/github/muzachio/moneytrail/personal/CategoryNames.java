package io.github.muzachio.moneytrail.personal;

import java.util.Optional;
import java.util.UUID;

/** Finds a category a new transaction may use by what a file calls it (ADR-0021). */
@FunctionalInterface
public interface CategoryNames {

    /**
     * The active category of this type with this name, ignoring case and the spaces around it: the
     * name the person typed, or a known one in English or in Portuguese, whichever language the app
     * shows them.
     *
     * @param type {@link TransactionType#EXPENSE} or {@link TransactionType#INCOME}: both have a
     *     "Gifts"; a transfer has no category
     */
    Optional<UUID> find(TransactionType type, String name);
}
