package io.github.muzachio.moneytrail.budgets.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.personal.CategoryLabel;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.BudgetsApi;
import io.github.muzachio.moneytrail.shared.api.model.BudgetLimit;
import io.github.muzachio.moneytrail.shared.api.model.BudgetList;
import io.github.muzachio.moneytrail.shared.api.model.CategoryIcon;
import io.github.muzachio.moneytrail.shared.api.model.CategoryKey;
import io.github.muzachio.moneytrail.shared.api.model.PositiveMoney;
import java.time.YearMonth;
import java.util.Currency;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BudgetsController implements BudgetsApi {

    private final Budgets budgets;

    BudgetsController(Budgets budgets) {
        this.budgets = budgets;
    }

    /** The schema has already checked that the month is {@code YYYY-MM}. */
    @Override
    public ResponseEntity<BudgetList> listBudgets(@Nullable String month) {
        YearMonth asked = month == null ? Budgets.currentMonth() : YearMonth.parse(month);
        return ResponseEntity.ok(new BudgetList(
                asked.toString(),
                budgets.in(asked, SignedIn.userId()).stream()
                        .map(BudgetsController::toApi)
                        .toList()));
    }

    @Override
    public ResponseEntity<io.github.muzachio.moneytrail.shared.api.model.Budget> setBudget(
            UUID categoryId, BudgetLimit body) {
        return ResponseEntity.ok(toApi(
                budgets.setFrom(Budgets.currentMonth(), SignedIn.userId(), categoryId, toMoney(body.getLimit()))));
    }

    @Override
    public ResponseEntity<Void> removeBudget(UUID categoryId) {
        budgets.removeFrom(Budgets.currentMonth(), SignedIn.userId(), categoryId);
        return ResponseEntity.noContent().build();
    }

    /**
     * The schema only checks for three capital letters, and {@link Currency} refuses a code it does
     * not know: such a code is not the category's currency either.
     */
    private static Money toMoney(PositiveMoney limit) {
        try {
            return new Money(limit.getAmountMinor(), Currency.getInstance(limit.getCurrency()));
        } catch (IllegalArgumentException unknownCurrency) {
            throw BudgetException.currencyMismatch(limit.getCurrency());
        }
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Budget toApi(Budget budget) {
        CategoryLabel label = budget.label();
        var body = new io.github.muzachio.moneytrail.shared.api.model.Budget(
                budget.categoryId(),
                CategoryIcon.fromValue(label.icon()),
                new PositiveMoney(
                        budget.limit().minor(), budget.limit().currency().getCurrencyCode()),
                toApi(budget.spent()),
                toApi(budget.left()));
        String key = label.key();
        if (key != null) {
            body.key(CategoryKey.fromValue(key));
        }
        if (label.name() != null) {
            body.name(label.name());
        }
        return body;
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Money toApi(Money money) {
        return new io.github.muzachio.moneytrail.shared.api.model.Money(
                money.minor(), money.currency().getCurrencyCode());
    }
}
