package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.shared.Money;
import io.github.muzachio.moneytrail.shared.api.RecurringApi;
import io.github.muzachio.moneytrail.shared.api.model.NewRecurringRule;
import io.github.muzachio.moneytrail.shared.api.model.PositiveMoney;
import io.github.muzachio.moneytrail.shared.api.model.RecurringFrequency;
import io.github.muzachio.moneytrail.shared.api.model.RecurringRule;
import io.github.muzachio.moneytrail.shared.api.model.RecurringRuleList;
import io.github.muzachio.moneytrail.shared.api.model.RecurringRuleStatus;
import io.github.muzachio.moneytrail.shared.api.model.RecurringRuleUpdate;
import io.github.muzachio.moneytrail.shared.api.model.TransactionType;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST} and {@code PATCH} take the {@code Idempotency-Key} header (api/openapi.yaml), since
 * both can record transactions, so shared.idempotency runs each of them once per key, in one
 * transaction with the stored response.
 */
@RestController
class RecurringRulesController implements RecurringApi {

    private final RecurringRules rules;

    RecurringRulesController(RecurringRules rules) {
        this.rules = rules;
    }

    @Override
    public ResponseEntity<RecurringRuleList> listRecurringRules() {
        return ResponseEntity.ok(new RecurringRuleList(rules.list(SignedIn.userId()).stream()
                .map(RecurringRulesController::toApi)
                .toList()));
    }

    @Override
    public ResponseEntity<RecurringRule> createRecurringRule(String idempotencyKey, NewRecurringRule newRule) {
        RepeatedTransaction transaction = RepeatedTransaction.of(
                toType(newRule.getType()),
                toMoney(newRule.getAmount()),
                newRule.getDescription(),
                newRule.getCategoryId(),
                newRule.getAccountId(),
                newRule.getFromAccountId(),
                newRule.getToAccountId());
        Schedule schedule =
                new Schedule(toFrequency(newRule.getFrequency()), newRule.getStartsOn(), newRule.getEndsOn());
        Rule created = rules.create(SignedIn.userId(), transaction, schedule);
        return ResponseEntity.status(HttpStatus.CREATED).body(toApi(created));
    }

    @Override
    public ResponseEntity<RecurringRule> getRecurringRule(UUID id) {
        return ResponseEntity.ok(toApi(rules.find(SignedIn.userId(), id)));
    }

    @Override
    public ResponseEntity<RecurringRule> updateRecurringRule(
            String idempotencyKey, UUID id, RecurringRuleUpdate update) {
        PositiveMoney amount = update.getAmount();
        RuleChange change = new RuleChange(
                amount == null ? null : toMoney(amount),
                update.getDescription(),
                update.getCategoryId(),
                update.getAccountId(),
                update.getFromAccountId(),
                update.getToAccountId(),
                update.getEndsOn(),
                Boolean.TRUE.equals(update.getNoEnd()),
                update.getPaused());
        return ResponseEntity.ok(toApi(rules.update(SignedIn.userId(), id, change)));
    }

    /**
     * The schema only checks for three capital letters, and {@link Currency} refuses a code it does
     * not know: such a code is not the accounts' currency either. A known one that is not theirs is
     * refused by {@code personal}, with the same code.
     */
    private static Money toMoney(PositiveMoney amount) {
        try {
            return new Money(amount.getAmountMinor(), Currency.getInstance(amount.getCurrency()));
        } catch (IllegalArgumentException unknownCurrency) {
            throw RecurringRuleException.currencyMismatch(amount.getCurrency());
        }
    }

    private static io.github.muzachio.moneytrail.personal.TransactionType toType(TransactionType type) {
        return switch (type) {
            case EXPENSE -> io.github.muzachio.moneytrail.personal.TransactionType.EXPENSE;
            case INCOME -> io.github.muzachio.moneytrail.personal.TransactionType.INCOME;
            case TRANSFER -> io.github.muzachio.moneytrail.personal.TransactionType.TRANSFER;
        };
    }

    private static Frequency toFrequency(RecurringFrequency frequency) {
        return switch (frequency) {
            case WEEKLY -> Frequency.WEEKLY;
            case MONTHLY -> Frequency.MONTHLY;
            case YEARLY -> Frequency.YEARLY;
        };
    }

    private static RecurringRule toApi(Rule rule) {
        RepeatedTransaction transaction = rule.transaction();
        Schedule schedule = rule.schedule();
        RecurringRule body = new RecurringRule(
                rule.id(),
                switch (transaction.type()) {
                    case EXPENSE -> TransactionType.EXPENSE;
                    case INCOME -> TransactionType.INCOME;
                    case TRANSFER -> TransactionType.TRANSFER;
                },
                new io.github.muzachio.moneytrail.shared.api.model.Money(
                        transaction.amount().minor(),
                        transaction.amount().currency().getCurrencyCode()),
                transaction.description(),
                switch (schedule.frequency()) {
                    case WEEKLY -> RecurringFrequency.WEEKLY;
                    case MONTHLY -> RecurringFrequency.MONTHLY;
                    case YEARLY -> RecurringFrequency.YEARLY;
                },
                schedule.startsOn(),
                toApi(rule.status()),
                rule.createdAt().atOffset(ZoneOffset.UTC));
        switch (transaction) {
            case RepeatedTransaction.Expense expense ->
                body.categoryId(expense.categoryId()).accountId(expense.accountId());
            case RepeatedTransaction.Income income ->
                body.categoryId(income.categoryId()).accountId(income.accountId());
            case RepeatedTransaction.Transfer transfer ->
                body.fromAccountId(transfer.fromAccountId()).toAccountId(transfer.toAccountId());
        }
        LocalDate endsOn = schedule.endsOn();
        if (endsOn != null) {
            body.endsOn(endsOn);
        }
        Rule.Pause pause = rule.pause();
        switch (rule.status()) {
            case ACTIVE -> body.nextOn(rule.nextOn());
            case PAUSED -> {
                if (pause != null) {
                    body.pausedAt(pause.at().atOffset(ZoneOffset.UTC));
                    String reason = pause.reason();
                    if (reason != null) {
                        body.pausedBecause(reason);
                    }
                }
            }
            case ENDED -> {}
        }
        return body;
    }

    private static RecurringRuleStatus toApi(Rule.Status status) {
        return switch (status) {
            case ACTIVE -> RecurringRuleStatus.ACTIVE;
            case PAUSED -> RecurringRuleStatus.PAUSED;
            case ENDED -> RecurringRuleStatus.ENDED;
        };
    }
}
