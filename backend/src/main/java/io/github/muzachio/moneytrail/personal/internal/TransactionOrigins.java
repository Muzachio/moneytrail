package io.github.muzachio.moneytrail.personal.internal;

import io.github.muzachio.moneytrail.personal.TransactionOrigin;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code transaction_origins} table (V25), which only this module writes (ADR-0018). */
@Repository
class TransactionOrigins {

    private final JdbcClient jdbc;

    TransactionOrigins(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void save(UUID entryId, TransactionOrigin origin) {
        jdbc.sql("INSERT INTO transaction_origins (entry_id, kind, source_id) VALUES (:entryId, :kind, :sourceId)")
                .param("entryId", entryId)
                .param("kind", origin.kind().name())
                .param("sourceId", origin.sourceId())
                .update();
    }

    void saveAll(List<UUID> entryIds, TransactionOrigin origin) {
        jdbc.sql("""
                        INSERT INTO transaction_origins (entry_id, kind, source_id)
                        SELECT entry_id, :kind, :sourceId FROM unnest(:entryIds) entry_id""")
                .param("entryIds", entryIds.toArray(UUID[]::new))
                .param("kind", origin.kind().name())
                .param("sourceId", origin.sourceId())
                .update();
    }

    /** Gives {@code correctionId} the origin of the version it replaces, if that one has any. */
    void carry(UUID replacedId, UUID correctionId) {
        jdbc.sql("""
                        INSERT INTO transaction_origins (entry_id, kind, source_id)
                        SELECT :correctionId, kind, source_id FROM transaction_origins WHERE entry_id = :replacedId""")
                .param("correctionId", correctionId)
                .param("replacedId", replacedId)
                .update();
    }

    /** An entry recorded from a source: a transaction, or one of the corrections that edited it. */
    record Recorded(UUID entryId, UUID sourceId) {}

    /** Every entry recorded from these sources, each version of an edited transaction included. */
    List<Recorded> from(TransactionOrigin.Kind kind, Collection<UUID> sourceIds) {
        if (sourceIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT entry_id, source_id FROM transaction_origins
                        WHERE kind = :kind AND source_id IN (:sourceIds)
                        ORDER BY entry_id""")
                .param("kind", kind.name())
                .param("sourceIds", sourceIds)
                .query((rs, row) ->
                        new Recorded(rs.getObject("entry_id", UUID.class), rs.getObject("source_id", UUID.class)))
                .list();
    }

    /** The origin of each of the entries that has one. */
    Map<UUID, TransactionOrigin> of(Collection<UUID> entryIds) {
        if (entryIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql("SELECT entry_id, kind, source_id FROM transaction_origins WHERE entry_id IN (:entryIds)")
                .param("entryIds", entryIds)
                .query((rs, row) -> Map.entry(
                        rs.getObject("entry_id", UUID.class),
                        new TransactionOrigin(
                                TransactionOrigin.Kind.valueOf(rs.getString("kind")),
                                rs.getObject("source_id", UUID.class))))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
