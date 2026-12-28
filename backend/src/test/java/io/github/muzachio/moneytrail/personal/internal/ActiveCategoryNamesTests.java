package io.github.muzachio.moneytrail.personal.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.muzachio.moneytrail.ledger.AccountKind;
import io.github.muzachio.moneytrail.personal.CategoryNames;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** How a file's category column finds a category (#147). */
class ActiveCategoryNamesTests {

    private static final UserCategory FOOD = known(KnownName.FOOD);
    private static final UserCategory GIFTS_RECEIVED = known(KnownName.GIFTS);
    private static final UserCategory GIFTS_GIVEN = known(KnownName.GIFTS_GIVEN);

    @Test
    void findsAKnownNameInEitherLanguageIgnoringCaseAndSpaces() {
        CategoryNames names = ActiveCategoryNames.of(List.of(FOOD));

        for (String name : List.of("Food", "food", "Alimentação", " ALIMENTAÇÃO ")) {
            assertThat(names.find(TransactionType.EXPENSE, name)).as(name).contains(FOOD.id());
        }
        assertThat(names.find(TransactionType.EXPENSE, "Foods")).isEmpty();
        assertThat(names.find(TransactionType.EXPENSE, "")).isEmpty();
    }

    @Test
    void tellsTheSameNameOfAnExpenseAndAnIncomeApart() {
        CategoryNames names = ActiveCategoryNames.of(List.of(GIFTS_RECEIVED, GIFTS_GIVEN));

        assertThat(names.find(TransactionType.EXPENSE, "Presentes")).contains(GIFTS_GIVEN.id());
        assertThat(names.find(TransactionType.INCOME, "Presentes")).contains(GIFTS_RECEIVED.id());
        assertThat(names.find(TransactionType.TRANSFER, "Presentes")).isEmpty();
    }

    @Test
    void prefersTheNameThePersonTyped() {
        UserCategory typed = category(AccountKind.EXPENSE, null, "Alimentação", false);
        CategoryNames names = ActiveCategoryNames.of(List.of(FOOD, typed));

        assertThat(names.find(TransactionType.EXPENSE, "alimentação")).contains(typed.id());
        assertThat(names.find(TransactionType.EXPENSE, "food")).contains(FOOD.id());
    }

    @Test
    void leavesOutArchivedCategories() {
        UserCategory archived = category(AccountKind.EXPENSE, null, "Old hobby", true);

        assertThat(ActiveCategoryNames.of(List.of(archived)).find(TransactionType.EXPENSE, "Old hobby"))
                .isEmpty();
    }

    private static UserCategory known(KnownName name) {
        return category(name.kind(), name, null, false);
    }

    private static UserCategory category(
            AccountKind kind, @Nullable KnownName key, @Nullable String name, boolean archived) {
        return new UserCategory(UUID.randomUUID(), kind, key, name, null, Icon.TAG, archived);
    }
}
