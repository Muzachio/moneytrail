package io.github.muzachio.moneytrail.recurring.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the daily job does ({@link DueOccurrencesJob}): records the occurrences due by a day,
 * one rule per database transaction, so a rule that fails rolls back alone and the others are
 * recorded all the same (ADR-0018). Running it twice records nothing twice: each rule's next day has
 * moved past what it recorded, in the transaction that recorded it.
 */
@Service
class DueOccurrences {

    private static final Logger log = LoggerFactory.getLogger(DueOccurrences.class);

    private final RuleStore rules;
    private final Occurrences occurrences;
    private final TransactionTemplate transactions;

    DueOccurrences(RuleStore rules, Occurrences occurrences, PlatformTransactionManager transactionManager) {
        this.rules = rules;
        this.occurrences = occurrences;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** How a run went: how many rules recorded, were paused or failed. */
    record Run(int recorded, int paused, int failed) {}

    /** What became of one rule: recorded, refused by personal, or no longer due once locked. */
    private sealed interface Outcome {

        record Recorded() implements Outcome {}

        record Refused(int version, String code) implements Outcome {}

        record NotDue() implements Outcome {}
    }

    Run recordDueBy(LocalDate today) {
        int recorded = 0;
        int paused = 0;
        int failed = 0;
        for (UUID ruleId : rules.dueBy(today)) {
            try {
                switch (recordDue(ruleId, today)) {
                    case Outcome.Recorded _ -> recorded++;
                    case Outcome.Refused refused -> {
                        if (pause(ruleId, refused)) {
                            paused++;
                        }
                    }
                    case Outcome.NotDue _ -> {}
                }
            } catch (RuntimeException e) {
                // Anything else, a bug or the database, is not the rule's: it is tried again on the next
                // run, which records the days missed meanwhile.
                failed++;
                log.error("Could not record the occurrences of recurring rule {}", ruleId, e);
            }
        }
        return new Run(recorded, paused, failed);
    }

    /**
     * Under the rule's lock, so a request that changes the rule meanwhile waits, and the rule is read
     * again here: it may have been paused, ended or recorded since the list of due rules was read. A
     * refusal of personal's marked the transaction for rollback, so it is rolled back here, quietly,
     * and the pause written in another one.
     */
    private Outcome recordDue(UUID ruleId, LocalDate today) {
        return Objects.requireNonNull(transactions.<Outcome>execute(status -> {
            Optional<Rule> due = rules.lock(ruleId)
                    .filter(found -> found.records() && !found.nextOn().isAfter(today));
            if (due.isEmpty()) {
                return new Outcome.NotDue();
            }
            Rule rule = due.get();
            try {
                occurrences.recordDue(rule, today);
                return new Outcome.Recorded();
            } catch (DomainException refusal) {
                status.setRollbackOnly();
                return new Outcome.Refused(rule.version(), refusal.code());
            }
        }));
    }

    /**
     * An occurrence that can no longer be recorded (its account or category was archived) pauses the
     * rule with personal's code, which the app shows, instead of failing every night. Only if nobody
     * changed the rule since: a person who just chose another account must not find it paused.
     */
    private boolean pause(UUID ruleId, Outcome.Refused refused) {
        boolean paused = Boolean.TRUE.equals(
                transactions.execute(status -> rules.pauseUnchanged(ruleId, refused.version(), refused.code())));
        if (paused) {
            log.info("Paused recurring rule {}: its occurrence was refused with {}", ruleId, refused.code());
        }
        return paused;
    }
}
