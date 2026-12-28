package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.shared.api.model.Language;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code push_subscriptions} table (V29), which only this module uses. */
@Repository
class DeviceStore {

    private static final String COLUMNS = "id, endpoint, p256dh, auth, language";

    private final JdbcClient jdbc;

    DeviceStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds the device, or updates it when the endpoint is known: an endpoint is one browser on one
     * device, so whoever is signed in there now is the person its notifications are for.
     *
     * @return the device's id, the same one for the same endpoint
     */
    UUID save(UUID userId, URI endpoint, DeviceKeys keys, Language language) {
        return jdbc.sql("""
                        INSERT INTO push_subscriptions (user_id, endpoint, p256dh, auth, language)
                        VALUES (:userId, :endpoint, :p256dh, :auth, :language)
                        ON CONFLICT (endpoint) DO UPDATE
                        SET user_id = excluded.user_id, p256dh = excluded.p256dh, auth = excluded.auth,
                            language = excluded.language
                        RETURNING id""")
                .param("userId", userId)
                .param("endpoint", endpoint.toString())
                .param("p256dh", keys.p256dh())
                .param("auth", keys.auth())
                .param("language", language.getValue())
                .query(UUID.class)
                .single();
    }

    List<Device> of(UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM push_subscriptions WHERE user_id = :userId ORDER BY id")
                .param("userId", userId)
                .query(DeviceStore::device)
                .list();
    }

    /** Only the person's own: another person's device is not found, as one that does not exist. */
    Optional<Device> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM push_subscriptions WHERE id = :id AND user_id = :userId")
                .param("id", id)
                .param("userId", userId)
                .query(DeviceStore::device)
                .optional();
    }

    /** Deletes the device, and tells whether the person had it. */
    boolean delete(UUID userId, UUID id) {
        return jdbc.sql("DELETE FROM push_subscriptions WHERE id = :id AND user_id = :userId")
                        .param("id", id)
                        .param("userId", userId)
                        .update()
                == 1;
    }

    private static Device device(ResultSet rs, int rowNum) throws SQLException {
        return new Device(
                rs.getObject("id", UUID.class),
                URI.create(rs.getString("endpoint")),
                new DeviceKeys(rs.getString("p256dh"), rs.getString("auth")),
                Language.fromValue(rs.getString("language")));
    }
}
