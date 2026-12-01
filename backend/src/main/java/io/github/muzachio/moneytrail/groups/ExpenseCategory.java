package io.github.muzachio.moneytrail.groups;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a group expense was for (#117, #132, ADR-0016): a category the app knows ({@code key}), or one
 * of the group's own ({@code groupCategoryId}, with its {@code name}), one of the two. Both have an
 * {@code icon} from the API's {@code CategoryIcon}. In the module's API because the expense events
 * carry it: the activity feed keeps the name and icon an expense had, and the mirror into a person's
 * ledger (ADR-0015) files a known key under their category with that key.
 *
 * <p>A label kept by {@code groups} next to the expense, never a ledger account: a group's ledger has
 * only its members' accounts, which is why their balances always add up to zero (ADR-0012).
 *
 * <p>Events are stored as JSON in the outbox until their listeners finish, so this also reads the
 * form events had before #132, when this was an enum of eight known categories ({@code "FOOD"}): a
 * publication still waiting when the new version starts is delivered, not left failing.
 *
 * @param key the known category's key, such as {@code food}
 * @param groupCategoryId the id of the group's own category
 * @param name the group's own category's name: its name now on an expense, the one it had then on an
 *     event
 * @param icon the known category's fixed icon, or the one the group's own category has
 */
public record ExpenseCategory(
        @Nullable String key,
        @Nullable UUID groupCategoryId,
        @Nullable String name,
        String icon) {

    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    public ExpenseCategory {
        Objects.requireNonNull(icon, "icon");
        if ((key == null) == (groupCategoryId == null)) {
            throw new IllegalArgumentException("An expense category is a known key or a group's own, one of the two");
        }
        if (key != null) {
            KnownExpenseCategory known = KnownExpenseCategory.ofKey(key);
            if (name != null || !known.icon().equals(icon)) {
                throw new IllegalArgumentException("A known category has no name and its own icon: " + key);
            }
        } else {
            Objects.requireNonNull(name, "A group's own category has a name");
        }
    }

    public static ExpenseCategory known(KnownExpenseCategory category) {
        return new ExpenseCategory(category.key(), null, null, category.icon());
    }

    public static ExpenseCategory own(UUID groupCategoryId, String name, String icon) {
        return new ExpenseCategory(null, groupCategoryId, name, icon);
    }

    /** The form before #132: the name of a constant of the eight-category enum, such as {@code FOOD}. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static ExpenseCategory fromEnumName(String name) {
        return known(KnownExpenseCategory.valueOf(name));
    }

    /** The category the app knows, when it is one. Not a getter, so it stays out of the JSON. */
    public Optional<KnownExpenseCategory> knownCategory() {
        return key == null ? Optional.empty() : KnownExpenseCategory.of(key);
    }
}
