package io.github.muzachio.moneytrail.groups;

import java.util.Arrays;
import java.util.Optional;

/**
 * The categories the app knows for group expenses (#132, ADR-0016): every expense key of the app's
 * list of names, so a group expense shows with the same name as a person's category, and a mirror into
 * a person's ledger (ADR-0015) can file it under their category with the same key. In the module's API
 * because the expense events carry it.
 *
 * <p>The list is written out here, not taken from {@code personal}: {@code groups} must not depend on
 * {@code personal}'s internals, and the mirror makes {@code personal} depend on {@code groups}. The same
 * keys, in the same order, are api/openapi.yaml's {@code GroupExpenseCategory} (the expense keys of its
 * {@code CategoryKey}) and the database's checks (V23, and the activity feed's in V24); tests keep them
 * equal.
 *
 * <p>Each one has a fixed icon from the API's {@code CategoryIcon}: the eight default categories keep
 * the ones a person's defaults have, and every other one has a picture of its own, so a group's list
 * never shows two known categories alike.
 */
public enum KnownExpenseCategory {
    HOUSING("housing", "Housing", "house"),
    FOOD("food", "Food", "utensils"),
    TRANSPORT("transport", "Transport", "tram-front"),
    BILLS("bills", "Bills", "receipt"),
    SHOPPING("shopping", "Shopping", "shopping-bag"),
    LEISURE("leisure", "Leisure", "ticket"),
    HEALTH("health", "Health", "heart"),
    OTHER("other", "Other", "tag"),
    GROCERIES("groceries", "Groceries", "shopping-cart"),
    RESTAURANTS("restaurants", "Restaurants", "utensils-crossed"),
    RENT("rent", "Rent", "key-round"),
    CONDO_FEES("condo-fees", "Condo fees", "building"),
    ELECTRICITY("electricity", "Electricity", "zap"),
    WATER("water", "Water", "droplet"),
    GAS("gas", "Gas", "flame"),
    PHONE_INTERNET("phone-internet", "Phone and internet", "smartphone"),
    SUBSCRIPTIONS("subscriptions", "Subscriptions", "repeat"),
    FUEL("fuel", "Fuel", "fuel"),
    TOLLS("tolls", "Tolls", "car"),
    INSURANCE("insurance", "Insurance", "shield"),
    PHARMACY("pharmacy", "Pharmacy", "pill"),
    PERSONAL_CARE("personal-care", "Personal care", "sparkles"),
    CLOTHES("clothes", "Clothes", "shirt"),
    GYM("gym", "Gym", "dumbbell"),
    EDUCATION("education", "Education", "graduation-cap"),
    KIDS("kids", "Kids", "baby"),
    PETS("pets", "Pets", "paw-print"),
    TRAVEL("travel", "Travel", "plane"),
    GIFTS_GIVEN("gifts-given", "Gifts", "gift"),
    TAXES("taxes", "Taxes", "landmark");

    private final String key;
    private final String english;
    private final String icon;

    KnownExpenseCategory(String key, String english, String icon) {
        this.key = key;
        this.english = english;
        this.icon = icon;
    }

    /** The key as the API and the database write it, such as {@code food}. */
    public String key() {
        return key;
    }

    /**
     * Its name in English, as personal.internal.KnownName has it: a group's own category cannot take
     * it, ignoring case (ADR-0016).
     */
    public String english() {
        return english;
    }

    /** Its icon's name in the API's {@code CategoryIcon}, such as {@code utensils}. */
    public String icon() {
        return icon;
    }

    public static Optional<KnownExpenseCategory> of(String key) {
        return Arrays.stream(values())
                .filter(category -> category.key.equals(key))
                .findFirst();
    }

    public static KnownExpenseCategory ofKey(String key) {
        return of(key).orElseThrow(() -> new IllegalArgumentException("Unknown expense category " + key));
    }
}
