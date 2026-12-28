package io.github.muzachio.moneytrail.ledger.internal;

import io.github.muzachio.moneytrail.ledger.JournalEntry;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.NewJournalEntry;
import io.github.muzachio.moneytrail.ledger.Posting;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Plain SQL for what JPA cannot say: an insert that gives way to a row another transaction added, and
 * thousands of entries sent in batches (Hibernate sends each posting alone, to read its generated id).
 */
@Repository
class LedgerInserts {

    private static final int BATCH_SIZE = 500;

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    LedgerInserts(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /**
     * Inserts the owner's ledger unless it has one. Against the unique (owner_type, owner_id)
     * constraint, an insert that meets a row added by a transaction still running waits for it:
     * after a commit it inserts nothing and returns empty, instead of failing the way a plain
     * INSERT would, which would also abort the caller's transaction (the sign-in).
     */
    Optional<UUID> insertIfAbsent(LedgerOwner owner) {
        return jdbc.sql("""
                        INSERT INTO ledgers (owner_type, owner_id) VALUES (:ownerType, :ownerId)
                        ON CONFLICT (owner_type, owner_id) DO NOTHING
                        RETURNING id""")
                .param("ownerType", owner.type().name())
                .param("ownerId", owner.id())
                .query(UUID.class)
                .optional();
    }

    /** The entries and their postings, which the caller checked; their ids are in the entries' order. */
    List<JournalEntry> insertAll(List<NewJournalEntry> newEntries) {
        List<UUID> ids = jdbc.sql("SELECT uuidv7() AS id FROM generate_series(1, :count) ORDER BY id")
                .param("count", newEntries.size())
                .query((row, rowNumber) -> row.getObject("id", UUID.class))
                .list();
        // Postgres keeps microseconds: the time returned now is the one read back later.
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        List<JournalEntry> entries = new ArrayList<>(newEntries.size());
        List<PostingOf> postings = new ArrayList<>();
        for (int i = 0; i < newEntries.size(); i++) {
            NewJournalEntry entry = newEntries.get(i);
            UUID id = ids.get(i);
            entries.add(new JournalEntry(
                    id,
                    entry.ledgerId(),
                    entry.occurredOn(),
                    entry.description(),
                    entry.createdBy(),
                    createdAt,
                    null,
                    null,
                    entry.postings()));
            entry.postings().forEach(posting -> postings.add(new PostingOf(id, posting)));
        }
        batches.batchUpdate("""
                INSERT INTO journal_entries (id, ledger_id, occurred_on, description, created_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""", entries, BATCH_SIZE, (insert, entry) -> {
            insert.setObject(1, entry.id());
            insert.setObject(2, entry.ledgerId());
            insert.setObject(3, entry.occurredOn());
            insert.setString(4, entry.description());
            insert.setObject(5, entry.createdBy());
            insert.setObject(6, entry.createdAt().atOffset(ZoneOffset.UTC));
        });
        batches.batchUpdate(
                "INSERT INTO postings (entry_id, account_id, currency, amount_minor) VALUES (?, ?, ?, ?)",
                postings,
                BATCH_SIZE,
                (insert, of) -> {
                    insert.setObject(1, of.entryId());
                    insert.setObject(2, of.posting().accountId());
                    insert.setString(3, of.posting().amount().currency().getCurrencyCode());
                    insert.setLong(4, of.posting().amount().minor());
                });
        return entries;
    }

    private record PostingOf(UUID entryId, Posting posting) {}
}
