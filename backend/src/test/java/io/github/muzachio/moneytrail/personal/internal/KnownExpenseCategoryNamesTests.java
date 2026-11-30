package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import io.github.muzachio.moneytrail.ledger.AccountKind;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * groups.KnownExpenseCategory writes out the expense names of this module's list, since {@code groups}
 * cannot read {@code personal}'s internals (ADR-0016). Here, where both can be seen, they must stay the
 * same: keys and English names, in the same order. The mirror (ADR-0015) files a known category under
 * the person's category with that key, and a group's own category cannot take an English name.
 */
class KnownExpenseCategoryNamesTests {

    @Test
    void groupsKnowEveryExpenseNameOfTheList() {
        assertThat(Arrays.stream(KnownExpenseCategory.values())
                        .map(category -> category.key() + " " + category.english()))
                .containsExactly(Arrays.stream(KnownName.values())
                        .filter(name -> name.kind() == AccountKind.EXPENSE)
                        .map(name -> name.key() + " " + name.english())
                        .toArray(String[]::new));
    }

    /** The eight default expense categories keep their icons in a group too. */
    @Test
    void theDefaultsHaveTheirOwnIconInAGroup() {
        for (DefaultCategory category : DefaultCategory.values()) {
            if (category.kind() == AccountKind.EXPENSE) {
                assertThat(KnownExpenseCategory.ofKey(category.key()).icon())
                        .isEqualTo(category.icon().value());
            }
        }
    }
}
