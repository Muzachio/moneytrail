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
    HOUSING("housing", "Housing", "Casa", "house"),
    FOOD("food", "Food", "Alimentação", "utensils"),
    TRANSPORT("transport", "Transport", "Transportes", "tram-front"),
    BILLS("bills", "Bills", "Faturas", "receipt"),
    SHOPPING("shopping", "Shopping", "Compras", "shopping-bag"),
    LEISURE("leisure", "Leisure", "Lazer", "ticket"),
    HEALTH("health", "Health", "Saúde", "heart"),
    OTHER("other", "Other", "Outros", "tag"),
    GROCERIES("groceries", "Groceries", "Supermercado", "shopping-cart"),
    RESTAURANTS("restaurants", "Restaurants", "Restaurantes", "utensils-crossed"),
    RENT("rent", "Rent", "Renda", "key-round"),
    CONDO_FEES("condo-fees", "Condo fees", "Condomínio", "building"),
    ELECTRICITY("electricity", "Electricity", "Luz", "zap"),
    WATER("water", "Water", "Água", "droplet"),
    GAS("gas", "Gas", "Gás", "flame"),
    PHONE_INTERNET("phone-internet", "Phone and internet", "Telecomunicações", "smartphone"),
    SUBSCRIPTIONS("subscriptions", "Subscriptions", "Subscrições", "repeat"),
    FUEL("fuel", "Fuel", "Combustível", "fuel"),
    TOLLS("tolls", "Tolls", "Portagens", "car"),
    INSURANCE("insurance", "Insurance", "Seguros", "shield"),
    PHARMACY("pharmacy", "Pharmacy", "Farmácia", "pill"),
    PERSONAL_CARE("personal-care", "Personal care", "Cuidados pessoais", "sparkles"),
    CLOTHES("clothes", "Clothes", "Roupa", "shirt"),
    GYM("gym", "Gym", "Ginásio", "dumbbell"),
    EDUCATION("education", "Education", "Educação", "graduation-cap"),
    KIDS("kids", "Kids", "Filhos", "baby"),
    PETS("pets", "Pets", "Animais", "paw-print"),
    TRAVEL("travel", "Travel", "Viagens", "plane"),
    GIFTS_GIVEN("gifts-given", "Gifts", "Presentes", "gift"),
    TAXES("taxes", "Taxes", "Impostos", "landmark");

    private final String key;
    private final String english;
    private final String portuguese;
    private final String icon;

    KnownExpenseCategory(String key, String english, String portuguese, String icon) {
        this.key = key;
        this.english = english;
        this.portuguese = portuguese;
        this.icon = icon;
    }

    /** The key as the API and the database write it, such as {@code food}. */
    public String key() {
        return key;
    }

    /**
     * Its name in English, as personal.internal.KnownName has it, and the app's translation. A group's
     * own category can take neither of them (ADR-0016).
     */
    public String english() {
        return english;
    }

    /** Its name in European Portuguese, as the app shows it (frontend/src/i18n/locales/pt-PT.json). */
    public String portuguese() {
        return portuguese;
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
