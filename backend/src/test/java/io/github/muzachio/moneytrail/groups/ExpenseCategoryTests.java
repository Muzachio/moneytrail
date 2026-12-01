package io.github.muzachio.moneytrail.groups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.model.CategoryIcon;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpenseCategory;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The known keys are written out three times (KnownExpenseCategory, api/openapi.yaml, the checks of
 * V23 and V24): these keep the first two equal, and their icons the API's. That they are the expense
 * keys of the app's list, with the same English names, is KnownExpenseCategoryNamesTests' to check, in
 * {@code personal}. The checks are covered by GroupExpensesApiTests and ActivityModuleTests, which
 * record an expense in each category.
 */
class ExpenseCategoryTests {

    private static final UUID GROUP = UUID.fromString("019a0000-0000-7000-8000-000000000001");
    private static final UUID PERSON = UUID.fromString("019a0000-0000-7000-8000-000000000002");

    /** Jackson as the app sets it up (application.yml), which the outbox stores events with. */
    private final JsonMapper json = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion ->
                    inclusion.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
            .build();

    @Test
    void hasTheSpecsKeysInTheSameOrder() {
        assertThat(Arrays.stream(KnownExpenseCategory.values()).map(KnownExpenseCategory::key))
                .containsExactly(Arrays.stream(GroupExpenseCategory.values())
                        .map(GroupExpenseCategory::getValue)
                        .toArray(String[]::new));
    }

    /** Each a picture the app can draw, and no two alike, so a group's list tells them apart. */
    @Test
    void hasAnIconOfTheSpecsEachItsOwn() {
        for (KnownExpenseCategory category : KnownExpenseCategory.values()) {
            assertThat(CategoryIcon.fromValue(category.icon())).isNotNull();
        }
        assertThat(Arrays.stream(KnownExpenseCategory.values()).map(KnownExpenseCategory::icon))
                .doesNotHaveDuplicates();
    }

    /**
     * The names a group's own category cannot take are the ones the app shows, in both its languages:
     * the frontend's translations of each key (#132).
     */
    @Test
    void hasTheNamesTheAppShowsInEachLanguage() {
        JsonNode english = namesIn("en.json");
        JsonNode portuguese = namesIn("pt-PT.json");
        for (KnownExpenseCategory category : KnownExpenseCategory.values()) {
            assertThat(category.english()).isEqualTo(english.get(category.key()).asString());
            assertThat(category.portuguese())
                    .isEqualTo(portuguese.get(category.key()).asString());
        }
    }

    private JsonNode namesIn(String file) {
        return json.readTree(Path.of("../frontend/src/i18n/locales", file).toFile())
                .get("categories")
                .get("names");
    }

    @Test
    void readsAKeyBack() {
        for (KnownExpenseCategory category : KnownExpenseCategory.values()) {
            assertThat(KnownExpenseCategory.ofKey(category.key())).isEqualTo(category);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> KnownExpenseCategory.ofKey("salary"));
    }

    @Test
    void isAKnownKeyOrAGroupsOwnCategoryOneOfTheTwo() {
        assertThat(ExpenseCategory.known(KnownExpenseCategory.GROCERIES))
                .isEqualTo(new ExpenseCategory("groceries", null, null, "shopping-cart"));
        assertThat(ExpenseCategory.known(KnownExpenseCategory.GROCERIES).knownCategory())
                .contains(KnownExpenseCategory.GROCERIES);
        assertThat(ExpenseCategory.own(GROUP, "Culture", "ticket").knownCategory())
                .isEmpty();

        assertThatIllegalArgumentException().isThrownBy(() -> new ExpenseCategory(null, null, null, "tag"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ExpenseCategory("food", GROUP, "Food", "utensils"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ExpenseCategory("food", null, null, "tag"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ExpenseCategory("travel2", null, null, "plane"));
    }

    @Test
    void goesThroughTheOutboxAndBack() {
        for (ExpenseCategory category : new ExpenseCategory[] {
            ExpenseCategory.known(KnownExpenseCategory.RENT), ExpenseCategory.own(GROUP, "Culture", "ticket")
        }) {
            GroupExpenseAdded event = added(category);

            assertThat(json.readValue(json.writeValueAsString(event), GroupExpenseAdded.class))
                    .isEqualTo(event);
        }
    }

    /**
     * An event stored before #132, when the category was an enum of eight: a publication still in the
     * outbox when the new version starts is read, not left failing.
     */
    @Test
    void readsAnEventStoredBeforeGroupsHadCategoriesOfTheirOwn() {
        String stored = json.writeValueAsString(added(ExpenseCategory.known(KnownExpenseCategory.FOOD)))
                .replaceFirst("\"category\":\\{[^}]*}", "\"category\":\"FOOD\"");
        assertThat(stored).contains("\"category\":\"FOOD\"");

        assertThat(json.readValue(stored, GroupExpenseAdded.class).category())
                .isEqualTo(ExpenseCategory.known(KnownExpenseCategory.FOOD));
    }

    private static GroupExpenseAdded added(ExpenseCategory category) {
        return new GroupExpenseAdded(
                GROUP,
                UUID.fromString("019a0000-0000-7000-8000-000000000003"),
                "Museum",
                category,
                new Money(1800, Currency.getInstance("EUR")),
                LocalDate.of(2026, 11, 28),
                PERSON,
                PERSON,
                Instant.parse("2026-11-28T18:00:00Z"));
    }
}
