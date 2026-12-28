package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.personal.CategoryNames;
import io.github.muzachio.moneytrail.personal.TransactionType;
import io.github.muzachio.moneytrail.shared.TypedText;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The active categories of a ledger by every name they answer to. */
final class ActiveCategoryNames implements CategoryNames {

    private record Name(TransactionType type, String name) {}

    private final Map<Name, UUID> categories;

    private ActiveCategoryNames(Map<Name, UUID> categories) {
        this.categories = categories;
    }

    /**
     * A typed name wins over a known one: the ledger only keeps the English names apart, so a person
     * may have typed "Alimentação" while they still have the default Food.
     */
    static ActiveCategoryNames of(Collection<UserCategory> all) {
        List<UserCategory> active =
                all.stream().filter(category -> !category.archived()).toList();
        Map<Name, UUID> categories = new HashMap<>();
        for (UserCategory category : active) {
            String typed = category.name();
            if (typed != null) {
                categories.putIfAbsent(name(typeOf(category), typed), category.id());
            }
        }
        for (UserCategory category : active) {
            KnownName known = category.key();
            if (known != null) {
                categories.putIfAbsent(name(typeOf(category), known.english()), category.id());
                categories.putIfAbsent(name(typeOf(category), known.portuguese()), category.id());
            }
        }
        return new ActiveCategoryNames(categories);
    }

    @Override
    public Optional<UUID> find(TransactionType type, String name) {
        return Optional.ofNullable(categories.get(name(type, name)));
    }

    private static TransactionType typeOf(UserCategory category) {
        return category.kind() == AccountKind.INCOME ? TransactionType.INCOME : TransactionType.EXPENSE;
    }

    private static Name name(TransactionType type, String name) {
        return new Name(type, TypedText.strip(name).toLowerCase(Locale.ROOT));
    }
}
