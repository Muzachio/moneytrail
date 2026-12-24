package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The user's recurring rules (ADR-0018). Making or changing one records its occurrences due by
 * today in the same database transaction, under {@code Idempotency-Key} the one that stores the
 * response too, so a retry finds the rule and its transactions, or neither.
 */
@Service
@Transactional
class RecurringRules {

    /** The calendar of the rules' days, personal's: the app is made for Portugal first. */
    static final ZoneId TIME_ZONE = ZoneId.of("Europe/Lisbon");

    /**
     * How long before today a new rule may start. What one request records at once stays small, 53
     * weekly occurrences at most, and a year back is as far as a person sets up the rent or the salary
     * they have had all along.
     */
    static final Period FURTHEST_BACK = Period.ofYears(1);

    private final RuleStore rules;
    private final Occurrences occurrences;
    private final PersonalTransactions transactions;

    RecurringRules(RuleStore rules, Occurrences occurrences, PersonalTransactions transactions) {
        this.rules = rules;
        this.occurrences = occurrences;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    List<Rule> list(UUID userId) {
        return rules.of(userId);
    }

    @Transactional(readOnly = true)
    Rule find(UUID userId, UUID ruleId) {
        return rules.find(userId, ruleId).orElseThrow(() -> RecurringRuleException.notFound(ruleId));
    }

    /**
     * Checked as {@code POST /v1/transactions} checks its first occurrence before anything is written,
     * even when that one is still to come, then saved, and the occurrences due by today recorded.
     */
    Rule create(UUID userId, RepeatedTransaction transaction, Schedule schedule) {
        LocalDate today = today();
        LocalDate earliest = today.minus(FURTHEST_BACK);
        if (schedule.startsOn().isBefore(earliest)) {
            throw RecurringRuleException.startsTooEarly(schedule.startsOn(), earliest);
        }
        transactions.check(userId, transaction.on(schedule.startsOn()), Set.of());
        return occurrences.recordDue(rules.insert(userId, transaction, schedule), today);
    }

    /**
     * Changes the rule under its lock, then records what is due by today: today's occurrence, when it
     * is resumed on one of its days. A rule that records after the change is checked in full; a paused
     * or ended one may keep the archived accounts and categories it had, since it records nothing, but
     * what the change names must be usable, and must be the user's.
     */
    Rule update(UUID userId, UUID ruleId, RuleChange change) {
        LocalDate today = today();
        Rule rule = rules.lock(userId, ruleId).orElseThrow(() -> RecurringRuleException.notFound(ruleId));
        Rule changed = rule.with(change, today, Instant.now().truncatedTo(ChronoUnit.MICROS));
        transactions.check(
                userId,
                changed.transaction().on(changed.nextOn()),
                changed.records() ? Set.of() : rule.transaction().accounts());
        return occurrences.recordDue(rules.save(changed), today);
    }

    static LocalDate today() {
        return LocalDate.now(TIME_ZONE);
    }
}
