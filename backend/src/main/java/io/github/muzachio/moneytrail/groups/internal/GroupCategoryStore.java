package io.github.muzachio.moneytrail.groups.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The categories of a group's own ({@code group_categories}, V23), which only this module writes. A
 * name already taken among the group's active categories, ignoring case, breaks the table's unique
 * index; Spring turns that into a {@code DuplicateKeyException}, which the caller maps.
 */
@Repository
class GroupCategoryStore {

    private static final String COLUMNS = "id, group_id, name, icon, archived_at IS NOT NULL AS archived";

    /** How a read locks the row, when the caller goes on to change it or to depend on it. */
    enum Lock {
        NONE(""),
        /** An expense that picks it: archiving it waits for the expense's transaction. */
        SHARE(" FOR SHARE"),
        UPDATE(" FOR UPDATE");

        private final String clause;

        Lock(String clause) {
            this.clause = clause;
        }
    }

    private final JdbcClient jdbc;

    GroupCategoryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Archived ones included, in the order they were created: ids are UUIDv7. */
    List<OwnCategory> list(UUID groupId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM group_categories WHERE group_id = :groupId ORDER BY id")
                .param("groupId", groupId)
                .query(GroupCategoryStore::row)
                .list();
    }

    /** A category of another group is not found, as one that does not exist. */
    Optional<OwnCategory> find(UUID groupId, UUID categoryId, Lock lock) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM group_categories WHERE id = :id AND group_id = :groupId"
                        + lock.clause)
                .param("id", categoryId)
                .param("groupId", groupId)
                .query(GroupCategoryStore::row)
                .optional();
    }

    OwnCategory insert(UUID groupId, String name, String icon, UUID createdBy) {
        return jdbc.sql("""
                        INSERT INTO group_categories (group_id, name, icon, created_by)
                        VALUES (:groupId, :name, :icon, :createdBy)
                        RETURNING\s""" + COLUMNS)
                .param("groupId", groupId)
                .param("name", name)
                .param("icon", icon)
                .param("createdBy", createdBy)
                .query(GroupCategoryStore::row)
                .single();
    }

    /** Archiving keeps the first time it was archived; restoring clears it. */
    OwnCategory update(OwnCategory category) {
        return jdbc.sql("""
                        UPDATE group_categories
                        SET name = :name,
                            icon = :icon,
                            archived_at = CASE WHEN :archived THEN coalesce(archived_at, now()) END
                        WHERE id = :id
                        RETURNING\s""" + COLUMNS)
                .param("id", category.id())
                .param("name", category.name())
                .param("icon", category.icon())
                .param("archived", category.archived())
                .query(GroupCategoryStore::row)
                .single();
    }

    private static OwnCategory row(ResultSet rs, int rowNum) throws SQLException {
        return new OwnCategory(
                rs.getObject("id", UUID.class),
                rs.getObject("group_id", UUID.class),
                rs.getString("name"),
                rs.getString("icon"),
                rs.getBoolean("archived"));
    }
}
