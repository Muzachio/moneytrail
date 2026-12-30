package io.github.muzachio.moneytrail.personal.internal;

import static io.github.muzachio.moneytrail.ledger.AccountKind.EXPENSE;
import static io.github.muzachio.moneytrail.ledger.AccountKind.INCOME;

import io.github.muzachio.moneytrail.ledger.AccountKind;
import java.util.Arrays;
import java.util.Optional;

/**
 * The category names the app knows (api/openapi.yaml, {@code CategoryKey}), which it shows in each
 * person's language. The first twelve are the default categories' names.
 *
 * <p>A category with one of these names keeps the key in {@code category_keys} and the English name
 * in the account's name, so the ledger's rule against repeated names (V8) compares known names in
 * one language: "Alimentação" and "Food" are the same name. The app shows them from its own
 * translations; the backend writes them only where it writes the whole text, the CSV export (#146)
 * and the notifications of budgets (#144), and KnownNameTranslationsTests keeps both names equal to
 * the app's translations and to V12's list.
 */
enum KnownName {
    HOUSING(EXPENSE, "housing", "Housing", "Casa"),
    FOOD(EXPENSE, "food", "Food", "Alimentação"),
    TRANSPORT(EXPENSE, "transport", "Transport", "Transportes"),
    BILLS(EXPENSE, "bills", "Bills", "Faturas"),
    SHOPPING(EXPENSE, "shopping", "Shopping", "Compras"),
    LEISURE(EXPENSE, "leisure", "Leisure", "Lazer"),
    HEALTH(EXPENSE, "health", "Health", "Saúde"),
    OTHER(EXPENSE, "other", "Other", "Outros"),
    SALARY(INCOME, "salary", "Salary", "Salário"),
    REFUNDS(INCOME, "refunds", "Refunds", "Reembolsos"),
    GIFTS(INCOME, "gifts", "Gifts", "Presentes"),
    OTHER_INCOME(INCOME, "other-income", "Other income", "Outras receitas"),
    GROCERIES(EXPENSE, "groceries", "Groceries", "Supermercado"),
    RESTAURANTS(EXPENSE, "restaurants", "Restaurants", "Restaurantes"),
    RENT(EXPENSE, "rent", "Rent", "Renda"),
    CONDO_FEES(EXPENSE, "condo-fees", "Condo fees", "Condomínio"),
    ELECTRICITY(EXPENSE, "electricity", "Electricity", "Luz"),
    WATER(EXPENSE, "water", "Water", "Água"),
    GAS(EXPENSE, "gas", "Gas", "Gás"),
    PHONE_INTERNET(EXPENSE, "phone-internet", "Phone and internet", "Telecomunicações"),
    SUBSCRIPTIONS(EXPENSE, "subscriptions", "Subscriptions", "Subscrições"),
    FUEL(EXPENSE, "fuel", "Fuel", "Combustível"),
    TOLLS(EXPENSE, "tolls", "Tolls", "Portagens"),
    INSURANCE(EXPENSE, "insurance", "Insurance", "Seguros"),
    PHARMACY(EXPENSE, "pharmacy", "Pharmacy", "Farmácia"),
    PERSONAL_CARE(EXPENSE, "personal-care", "Personal care", "Cuidados pessoais"),
    CLOTHES(EXPENSE, "clothes", "Clothes", "Roupa"),
    GYM(EXPENSE, "gym", "Gym", "Ginásio"),
    EDUCATION(EXPENSE, "education", "Education", "Educação"),
    KIDS(EXPENSE, "kids", "Kids", "Filhos"),
    PETS(EXPENSE, "pets", "Pets", "Animais"),
    TRAVEL(EXPENSE, "travel", "Travel", "Viagens"),
    GIFTS_GIVEN(EXPENSE, "gifts-given", "Gifts", "Presentes"),
    TAXES(EXPENSE, "taxes", "Taxes", "Impostos"),
    FREELANCE(INCOME, "freelance", "Freelance", "Trabalhos extra"),
    BONUS(INCOME, "bonus", "Bonus", "Bónus"),
    INTEREST(INCOME, "interest", "Interest", "Juros"),
    DIVIDENDS(INCOME, "dividends", "Dividends", "Dividendos"),
    HOLIDAY_ALLOWANCE(INCOME, "holiday-allowance", "Holiday allowance", "Subsídio de férias"),
    CHRISTMAS_ALLOWANCE(INCOME, "christmas-allowance", "Christmas allowance", "Subsídio de Natal"),
    SALES(INCOME, "sales", "Sales", "Vendas"),
    PENSION(INCOME, "pension", "Pension", "Reforma");

    private final AccountKind kind;
    private final String key;
    private final String english;
    private final String portuguese;

    KnownName(AccountKind kind, String key, String english, String portuguese) {
        this.kind = kind;
        this.key = key;
        this.english = english;
        this.portuguese = portuguese;
    }

    AccountKind kind() {
        return kind;
    }

    /** The name of the key in the API and in {@code category_keys}. */
    String key() {
        return key;
    }

    /** The name kept as the account's name, which the rule against repeated names compares. */
    String english() {
        return english;
    }

    /** The name the app shows in Portuguese (pt-PT). */
    String portuguese() {
        return portuguese;
    }

    static Optional<KnownName> of(String key) {
        return Arrays.stream(values()).filter(name -> name.key.equals(key)).findFirst();
    }
}
