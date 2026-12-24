package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.personal.PersonalTransactions;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a rule's occurrences through {@code personal}, with the rule as their origin (ADR-0018).
 * The request that makes or changes a rule and the daily job both come here, in a database
 * transaction of their own that made the rule or holds its lock.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class Occurrences {

    private final PersonalTransactions transactions;
    private final RuleStore rules;

    Occurrences(PersonalTransactions transactions, RuleStore rules) {
        this.transactions = transactions;
        this.rules = rules;
    }

    /**
     * Records every occurrence due by {@code today}, oldest first, and moves the rule's next day past
     * them: the days missed while the app was down are caught up here. Each entry and its row in
     * {@code recurring_occurrences} are written in the caller's transaction, so neither exists without
     * the other, and the row's primary key refuses a day recorded already. A refusal of personal's
     * (an archived account) is thrown, and the caller's transaction is rolled back with all of it.
     *
     * @return the rule as saved, unchanged when nothing was due or it does not record
     */
    Rule recordDue(Rule rule, LocalDate today) {
        if (!rule.records()) {
            return rule;
        }
        Schedule.Due due = rule.schedule().due(rule.nextOn(), today);
        for (LocalDate day : due.days()) {
            UUID entryId = transactions.record(rule.userId(), rule.transaction().on(day), rule.origin());
            rules.saveOccurrence(rule.id(), day, entryId);
        }
        return due.days().isEmpty() ? rule : rules.save(rule.withNextOn(due.nextOn()));
    }
}
