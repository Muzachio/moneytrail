package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.groups.ExpenseCategory;
import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import io.github.muzachio.moneytrail.groups.internal.Split.MemberShare;
import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.GroupExpensesApi;
import io.github.muzachio.moneytrail.shared.api.model.CategoryIcon;
import io.github.muzachio.moneytrail.shared.api.model.ExpenseShare;
import io.github.muzachio.moneytrail.shared.api.model.ExpenseSplit;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategoryLabel;
import io.github.muzachio.moneytrail.shared.api.model.GroupEntry;
import io.github.muzachio.moneytrail.shared.api.model.GroupEntryPage;
import io.github.muzachio.moneytrail.shared.api.model.GroupEntryType;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpense;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpenseCategory;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpenseDetail;
import io.github.muzachio.moneytrail.shared.api.model.GroupExpenseReversal;
import io.github.muzachio.moneytrail.shared.api.model.GroupTrailStep;
import io.github.muzachio.moneytrail.shared.api.model.NewGroupExpense;
import io.github.muzachio.moneytrail.shared.api.model.NewSplitMember;
import io.github.muzachio.moneytrail.shared.api.model.PositiveMoney;
import io.github.muzachio.moneytrail.shared.api.model.TrailAction;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * Both {@code POST}s take the {@code Idempotency-Key} header (api/openapi.yaml), so
 * shared.idempotency runs each of them once per key, in one transaction with the stored response.
 */
@RestController
class GroupExpensesController implements GroupExpensesApi {

    private final GroupExpenses expenses;

    GroupExpensesController(GroupExpenses expenses) {
        this.expenses = expenses;
    }

    @Override
    public ResponseEntity<GroupExpense> createGroupExpense(
            String idempotencyKey, UUID id, NewGroupExpense newGroupExpense) {
        Expense recorded = expenses.record(SignedIn.userId(), id, toExpense(newGroupExpense));
        return ResponseEntity.status(HttpStatus.CREATED).body(toApi(recorded));
    }

    /**
     * The group's list, settlements included. The schema has already checked the cursor's length and
     * the limit's range.
     */
    @Override
    public ResponseEntity<GroupEntryPage> listGroupExpenses(UUID id, @Nullable String cursor, Integer limit) {
        MovementPage page = expenses.list(SignedIn.userId(), id, cursor, limit);
        GroupEntryPage body = new GroupEntryPage(
                page.items().stream().map(GroupExpensesController::toEntry).toList());
        String nextCursor = page.nextCursor();
        if (nextCursor != null) {
            body.nextCursor(nextCursor);
        }
        return ResponseEntity.ok(body);
    }

    @Override
    public ResponseEntity<GroupExpenseDetail> getGroupExpense(UUID id, UUID expenseId) {
        return ResponseEntity.ok(toApi(expenses.find(SignedIn.userId(), id, expenseId)));
    }

    @Override
    public ResponseEntity<GroupExpenseDetail> reverseGroupExpense(
            String idempotencyKey, UUID id, UUID expenseId, @Nullable GroupExpenseReversal groupExpenseReversal) {
        NewGroupExpense replacement = groupExpenseReversal == null ? null : groupExpenseReversal.getReplacement();
        NewExpense correction = replacement == null ? null : toExpense(replacement);
        return ResponseEntity.ok(toApi(expenses.reverse(SignedIn.userId(), id, expenseId, correction)));
    }

    /**
     * The schema cannot say that {@code value} goes with every method but one, so this does. A value
     * sent with an equal split is refused rather than ignored: it most likely means the client sent
     * the wrong method.
     */
    private static NewExpense toExpense(NewGroupExpense body) {
        SplitMethod method = toMethod(body.getSplit().getMethod());
        List<SplitInput> inputs = body.getSplit().getMembers().stream()
                .map(member -> new SplitInput(member.getUserId(), valueOf(member, method)))
                .toList();
        return new NewExpense(
                toMoney(body.getAmount()),
                body.getOccurredOn(),
                body.getDescription(),
                choiceOf(body.getCategory(), body.getGroupCategoryId()),
                body.getPaidBy(),
                method,
                inputs);
    }

    /** {@link CategoryChoice} refuses both and neither with {@code 400}, which the schema cannot say. */
    private static CategoryChoice choiceOf(@Nullable GroupExpenseCategory known, @Nullable UUID groupCategoryId) {
        return new CategoryChoice(known == null ? null : KnownExpenseCategory.ofKey(known.getValue()), groupCategoryId);
    }

    private static long valueOf(NewSplitMember member, SplitMethod method) {
        Long value = member.getValue();
        if (method == SplitMethod.EQUALLY) {
            if (value != null) {
                throw GroupExpenseException.badRequest("Leave value out when splitting equally.");
            }
            return 1;
        }
        if (value == null) {
            throw GroupExpenseException.badRequest(
                    "Each member of the split needs a value, except when splitting equally.");
        }
        return value;
    }

    /**
     * The schema only checks for three capital letters, and {@link Currency} refuses a code it does
     * not know: such a code is not the group's currency either.
     */
    private static Money toMoney(PositiveMoney amount) {
        try {
            return new Money(amount.getAmountMinor(), Currency.getInstance(amount.getCurrency()));
        } catch (IllegalArgumentException unknownCurrency) {
            throw GroupExpenseException.currencyMismatch(amount.getCurrency());
        }
    }

    private static SplitMethod toMethod(io.github.muzachio.moneytrail.shared.api.model.SplitMethod method) {
        return switch (method) {
            case EQUALLY -> SplitMethod.EQUALLY;
            case SHARES -> SplitMethod.SHARES;
            case PERCENTAGES -> SplitMethod.PERCENTAGES;
            case EXACT_AMOUNTS -> SplitMethod.EXACT_AMOUNTS;
        };
    }

    private static io.github.muzachio.moneytrail.shared.api.model.SplitMethod toApi(SplitMethod method) {
        return switch (method) {
            case EQUALLY -> io.github.muzachio.moneytrail.shared.api.model.SplitMethod.EQUALLY;
            case SHARES -> io.github.muzachio.moneytrail.shared.api.model.SplitMethod.SHARES;
            case PERCENTAGES -> io.github.muzachio.moneytrail.shared.api.model.SplitMethod.PERCENTAGES;
            case EXACT_AMOUNTS -> io.github.muzachio.moneytrail.shared.api.model.SplitMethod.EXACT_AMOUNTS;
        };
    }

    private static GroupExpenseDetail toApi(ExpenseHistory history) {
        GroupExpenseDetail body = new GroupExpenseDetail(
                toApi(history.expense()),
                history.trail().stream().map(GroupExpensesController::toApi).toList());
        UUID currentId = history.currentId();
        if (currentId != null) {
            body.currentId(currentId);
        }
        return body;
    }

    /** Also for the trail of a settlement. */
    static GroupTrailStep toApi(TrailStep step) {
        GroupTrailStep body = new GroupTrailStep(
                step.entryId(),
                switch (step.action()) {
                    case RECORDED -> TrailAction.RECORDED;
                    case REVERSED -> TrailAction.REVERSED;
                    case CORRECTED -> TrailAction.CORRECTED;
                },
                toApi(step.amount()),
                step.recordedBy(),
                utc(step.recordedAt()));
        ExpenseCategory category = step.category();
        if (category != null) {
            String key = category.key();
            if (key != null) {
                body.category(GroupExpenseCategory.fromValue(key));
            } else {
                body.groupCategory(labelOf(category));
            }
        }
        UUID reversesEntryId = step.reversesEntryId();
        if (reversesEntryId != null) {
            body.reversesEntryId(reversesEntryId);
        }
        return body;
    }

    private static GroupEntry toEntry(Movement movement) {
        return switch (movement) {
            case Expense expense -> new GroupEntry(GroupEntryType.EXPENSE).expense(toApi(expense));
            case Settlement settlement ->
                new GroupEntry(GroupEntryType.SETTLEMENT).settlement(SettlementsController.toApi(settlement));
        };
    }

    private static GroupExpense toApi(Expense expense) {
        GroupExpense body = new GroupExpense(
                expense.id(),
                toApi(expense.amount()),
                expense.occurredOn(),
                expense.description(),
                expense.paidBy(),
                new ExpenseSplit(
                        toApi(expense.split().method()),
                        expense.split().shares().stream()
                                .map(GroupExpensesController::toApi)
                                .toList()),
                expense.recordedBy(),
                utc(expense.recordedAt()),
                expense.edited(),
                expense.reversed());
        String key = expense.category().key();
        return key != null
                ? body.category(GroupExpenseCategory.fromValue(key))
                : body.groupCategory(labelOf(expense.category()));
    }

    /** A category of the group's own, with its name and icon now (api/openapi.yaml, GroupCategoryLabel). */
    private static GroupCategoryLabel labelOf(ExpenseCategory category) {
        return new GroupCategoryLabel(
                Objects.requireNonNull(category.groupCategoryId()),
                Objects.requireNonNull(category.name()),
                CategoryIcon.fromValue(category.icon()));
    }

    private static ExpenseShare toApi(MemberShare share) {
        return new ExpenseShare(share.memberId(), share.input(), toApi(share.share()));
    }

    static io.github.muzachio.moneytrail.shared.api.model.Money toApi(Money money) {
        return new io.github.muzachio.moneytrail.shared.api.model.Money(
                money.minor(), money.currency().getCurrencyCode());
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
