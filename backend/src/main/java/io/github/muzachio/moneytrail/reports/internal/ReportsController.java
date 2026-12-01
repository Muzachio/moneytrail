package io.github.muzachio.moneytrail.reports.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.personal.CategoryLabel;
import io.github.muzachio.moneytrail.reports.internal.GroupSpendingReports.CategoryPart;
import io.github.muzachio.moneytrail.reports.internal.GroupSpendingReports.GroupSpending;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.ReportsApi;
import io.github.muzachio.moneytrail.shared.api.model.CategoryIcon;
import io.github.muzachio.moneytrail.shared.api.model.CategoryKey;
import io.github.muzachio.moneytrail.shared.api.model.CategorySpending;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategoryLabel;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategorySpending;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpenseCategory;
import io.github.muzachio.moneytrail.shared.api.model.GroupMonthSpending;
import io.github.muzachio.moneytrail.shared.api.model.GroupSpendingReport;
import io.github.muzachio.moneytrail.shared.api.model.MonthTotals;
import io.github.muzachio.moneytrail.shared.api.model.ReportGrouping;
import io.github.muzachio.moneytrail.shared.api.model.SpendingReport;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReportsController implements ReportsApi {

    private final SpendingReports reports;
    private final GroupSpendingReports groupReports;

    ReportsController(SpendingReports reports, GroupSpendingReports groupReports) {
        this.reports = reports;
        this.groupReports = groupReports;
    }

    /** The schema has already checked the grouping and that a month is `YYYY-MM`. */
    @Override
    public ResponseEntity<GroupSpendingReport> getGroupSpending(
            ReportGrouping groupBy, UUID id, @Nullable String month) {
        YearMonth period = month == null ? null : YearMonth.parse(month);
        GroupSpending spending = switch (groupBy) {
            case CATEGORY -> groupReports.byCategory(id, SignedIn.userId(), period);
            case MONTH -> groupReports.byMonth(id, SignedIn.userId(), period);
        };
        GroupSpendingReport body = new GroupSpendingReport(toApi(spending.spending()), toApi(spending.myShare()));
        if (groupBy == ReportGrouping.CATEGORY) {
            body.categories(
                    spending.categories().stream().map(ReportsController::toApi).toList());
        } else {
            body.months(spending.months().stream()
                    .map(part -> new GroupMonthSpending(
                            part.month().toString(), toApi(part.spending()), toApi(part.myShare())))
                    .toList());
        }
        return ResponseEntity.ok(body);
    }

    private static GroupCategorySpending toApi(CategoryPart part) {
        GroupCategorySpending body = new GroupCategorySpending(toApi(part.spending()), toApi(part.myShare()));
        String key = part.key();
        UUID groupCategoryId = part.groupCategoryId();
        if (key != null) {
            body.category(GroupExpenseCategory.fromValue(key));
        } else if (groupCategoryId != null) {
            body.groupCategory(new GroupCategoryLabel(
                    groupCategoryId,
                    Objects.requireNonNull(part.name()),
                    CategoryIcon.fromValue(Objects.requireNonNull(part.icon()))));
        }
        return body;
    }

    /**
     * The schema has already checked that both days and the grouping are there and well formed;
     * {@link ReportPeriod} checks that they make a period.
     */
    @Override
    public ResponseEntity<SpendingReport> getSpendingReport(LocalDate from, LocalDate to, ReportGrouping groupBy) {
        ReportPeriod period = new ReportPeriod(from, to);
        return ResponseEntity.ok(
                switch (groupBy) {
                    case CATEGORY -> toApi(reports.byCategory(SignedIn.userId(), period));
                    case MONTH -> toApi(reports.byMonth(SignedIn.userId(), period));
                });
    }

    @Override
    public ResponseEntity<io.github.muzachio.moneytrail.shared.api.model.IncomeAllocation> getIncomeAllocation(
            LocalDate from, LocalDate to) {
        IncomeAllocation allocation = reports.allocation(SignedIn.userId(), new ReportPeriod(from, to));
        return ResponseEntity.ok(new io.github.muzachio.moneytrail.shared.api.model.IncomeAllocation(
                toApi(allocation.income()),
                toApi(allocation.spending()),
                toApi(allocation.invested()),
                toApi(allocation.saved()),
                toApi(allocation.savingsAccounts())));
    }

    private static SpendingReport toApi(SpendingByCategory report) {
        return new SpendingReport(toApi(report.income()), toApi(report.spending()))
                .categories(report.categories().stream()
                        .map(ReportsController::toApi)
                        .toList());
    }

    private static SpendingReport toApi(SpendingByMonth report) {
        return new SpendingReport(toApi(report.income()), toApi(report.spending()))
                .months(report.months().stream().map(ReportsController::toApi).toList());
    }

    private static CategorySpending toApi(SpendingByCategory.CategorySpending category) {
        CategoryLabel label = category.label();
        CategorySpending body = new CategorySpending(
                category.categoryId(), CategoryIcon.fromValue(label.icon()), toApi(category.spending()));
        String key = label.key();
        if (key != null) {
            body.key(CategoryKey.fromValue(key));
        }
        if (label.name() != null) {
            body.name(label.name());
        }
        return body;
    }

    private static MonthTotals toApi(SpendingByMonth.MonthTotals month) {
        return new MonthTotals(month.month().toString(), toApi(month.income()), toApi(month.spending()));
    }

    private static io.github.muzachio.moneytrail.shared.api.model.Money toApi(Money money) {
        return new io.github.muzachio.moneytrail.shared.api.model.Money(
                money.minor(), money.currency().getCurrencyCode());
    }
}
