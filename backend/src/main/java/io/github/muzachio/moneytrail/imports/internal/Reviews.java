package io.github.muzachio.moneytrail.imports.internal;

import static java.util.Comparator.comparingLong;
import static java.util.stream.Collectors.groupingBy;

import io.github.muzachio.moneytrail.imports.internal.ReviewedRow.Duplicate;
import io.github.muzachio.moneytrail.personal.AccountMovement;
import io.github.muzachio.moneytrail.personal.CategoryNames;
import io.github.muzachio.moneytrail.personal.PersonalLedgerQueries;
import io.github.muzachio.moneytrail.personal.TransactionType;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Compares a statement's rows with what the person already has: suggests each one's category and
 * spots the ones the account seems to have already (ADR-0021).
 */
@Component
class Reviews {

    /** A card payment reaches the statement a few days after the person typed it. */
    private static final int DAYS_APART = 3;

    private final ImportStore imports;
    private final PersonalLedgerQueries ledgers;

    Reviews(ImportStore imports, PersonalLedgerQueries ledgers) {
        this.imports = imports;
        this.ledgers = ledgers;
    }

    /** In the rows' order. In the caller's transaction, so everything is read together. */
    List<ReviewedRow> review(UUID userId, UUID accountId, List<StatementRow> rows) {
        List<StatementRow.Read> readable = rows.stream()
                .filter(StatementRow.Read.class::isInstance)
                .map(StatementRow.Read.class::cast)
                .toList();
        if (readable.isEmpty()) {
            return rows.stream().map(Reviews::unreadable).toList();
        }
        UUID ledgerId = ledgers.ledgerOf(userId).orElseThrow();
        List<String> hashes = Hashes.ofRows(readable);
        Map<String, UUID> importedBefore = imports.importedRows(accountId, hashes);
        Suggestions suggestions = suggestions(userId, ledgerId, readable);
        Lookalikes lookalikes = lookalikes(ledgerId, accountId, readable, new HashSet<>(importedBefore.values()));

        List<ReviewedRow> reviewed = new ArrayList<>(rows.size());
        int next = 0;
        for (StatementRow row : rows) {
            if (row instanceof StatementRow.Read read) {
                String hash = hashes.get(next++);
                Duplicate duplicate = importedBefore.containsKey(hash)
                        ? new Duplicate.ImportedBefore()
                        : lookalikes
                                .of(read)
                                .<Duplicate>map(Duplicate.LooksRecorded::new)
                                .orElseGet(Duplicate.None::new);
                reviewed.add(new ReviewedRow.Readable(
                        read, hash, suggestions.of(read).orElse(null), duplicate));
            } else {
                reviewed.add(unreadable(row));
            }
        }
        return List.copyOf(reviewed);
    }

    private static ReviewedRow unreadable(StatementRow row) {
        return switch (row) {
            case StatementRow.Unreadable(int line, StatementRow.Problem problem) ->
                new ReviewedRow.Unreadable(line, problem);
            case StatementRow.Read read -> throw new IllegalArgumentException("Line " + read.line() + " can be read");
        };
    }

    private Suggestions suggestions(UUID userId, UUID ledgerId, List<StatementRow.Read> rows) {
        Set<String> descriptions = new HashSet<>();
        rows.forEach(row -> descriptions.add(Hashes.ofDescription(row.description())));
        return new Suggestions(
                ledgers.activeCategoryNames(ledgerId),
                ledgers.activeCategories(ledgerId),
                imports.chosenCategories(userId, descriptions));
    }

    /**
     * @param active the categories a new transaction may use, with the type each one takes: one chosen
     *     in an earlier import may be archived since, or be of the other type
     */
    private record Suggestions(CategoryNames names, Map<UUID, TransactionType> active, Map<String, UUID> chosenBefore) {

        Optional<UUID> of(StatementRow.Read row) {
            return names.find(row.type(), row.category())
                    .or(() -> Optional.ofNullable(chosenBefore.get(Hashes.ofDescription(row.description())))
                            .filter(id -> active.get(id) == row.type()));
        }
    }

    /**
     * The transactions the rows are compared with. Those that rows of this same file were recorded as
     * are left out: yesterday's coffee, imported last week, is not today's. One edited since has
     * another id and stays in, which at worst asks the person about a row that is new.
     */
    private Lookalikes lookalikes(
            UUID ledgerId, UUID accountId, List<StatementRow.Read> rows, Set<UUID> recordedFromThisFile) {
        List<LocalDate> days =
                rows.stream().map(StatementRow.Read::occurredOn).sorted().toList();
        List<AccountMovement> movements = ledgers.movements(
                ledgerId,
                accountId,
                days.getFirst().minusDays(DAYS_APART),
                days.getLast().plusDays(DAYS_APART));
        return new Lookalikes(movements.stream()
                .filter(movement -> !recordedFromThisFile.contains(movement.transactionId()))
                .collect(groupingBy(movement -> movement.amount().minor())));
    }

    private record Lookalikes(Map<Long, List<AccountMovement>> byAmount) {

        /** The closest in days, the newest of those as close. */
        Optional<AccountMovement> of(StatementRow.Read row) {
            return byAmount.getOrDefault(row.amountMinor(), List.of()).stream()
                    .filter(movement -> daysApart(row, movement) <= DAYS_APART)
                    .min(comparingLong(movement -> daysApart(row, movement)));
        }

        private static long daysApart(StatementRow.Read row, AccountMovement movement) {
            return Math.abs(ChronoUnit.DAYS.between(row.occurredOn(), movement.occurredOn()));
        }
    }
}
