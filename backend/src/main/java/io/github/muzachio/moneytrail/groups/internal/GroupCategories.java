package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.groups.ExpenseCategory;
import io.github.muzachio.moneytrail.groups.KnownExpenseCategory;
import io.github.muzachio.moneytrail.groups.internal.GroupStore.Row;
import io.github.muzachio.moneytrail.shared.TypedText;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The categories of a group's own (#132, ADR-0016), next to the ones the app knows ({@link
 * KnownExpenseCategory}). Any member can create, rename, change the icon of, archive and restore any of
 * them, as any member can edit any expense: a group's categories belong to the group, not to who made
 * them. Labels, never ledger accounts (ADR-0012).
 */
@Service
@Transactional
class GroupCategories {

    /** As for a person's own category with no icon picked (api/openapi.yaml, NewGroupCategory). */
    private static final String DEFAULT_ICON = "tag";

    private final Groups groups;
    private final GroupStore groupStore;
    private final GroupCategoryStore store;

    GroupCategories(Groups groups, GroupStore groupStore, GroupCategoryStore store) {
        this.groups = groups;
        this.groupStore = groupStore;
        this.store = store;
    }

    @Transactional(readOnly = true)
    List<OwnCategory> list(UUID userId, UUID groupId) {
        Row group = groupStore
                .findForMember(groupId, userId, GroupStore.Lock.NONE)
                .orElseThrow(() -> GroupException.notFound(groupId));
        return store.list(group.id());
    }

    /** An archived group takes none: {@link Groups#forPosting} refuses it, and keeps it from being archived meanwhile. */
    OwnCategory create(UUID userId, UUID groupId, String name, @Nullable String icon) {
        Row group = groups.forPosting(userId, groupId);
        String checked = checkedName(name);
        return named(() -> store.insert(group.id(), checked, icon == null ? DEFAULT_ICON : icon, userId));
    }

    /**
     * Changes what is sent. The row is locked first, so two members changing the same category take
     * turns, and an expense picking it ({@link #forExpense}) waits for an archive to commit.
     */
    OwnCategory update(
            UUID userId,
            UUID groupId,
            UUID categoryId,
            @Nullable String name,
            @Nullable String icon,
            @Nullable Boolean archived) {
        if (name == null && icon == null && archived == null) {
            throw GroupCategoryException.badRequest("Send a name, an icon, archived, or several of them.");
        }
        Row group = groups.forPosting(userId, groupId);
        OwnCategory current = store.find(group.id(), categoryId, GroupCategoryStore.Lock.UPDATE)
                .orElseThrow(() -> GroupCategoryException.notFound(categoryId));
        OwnCategory changed = new OwnCategory(
                current.id(),
                current.groupId(),
                name == null ? current.name() : checkedName(name),
                icon == null ? current.icon() : icon,
                archived == null ? current.archived() : archived);
        return named(() -> store.update(changed));
    }

    /**
     * The category of an expense the group records or corrects, as its events and its reply carry it.
     * A category of the group's own must be one of this group's, and active: a share lock keeps it from
     * being archived until the expense's transaction ends. A correction may keep the archived category
     * of the version it replaces, as for a personal transaction: refusing it would keep a mistake in
     * the amount until someone restored the category.
     *
     * @param replaced the category of the version a correction replaces; null for a new expense
     */
    ExpenseCategory forExpense(Row group, CategoryChoice choice, @Nullable ExpenseCategory replaced) {
        KnownExpenseCategory known = choice.known();
        if (known != null) {
            return ExpenseCategory.known(known);
        }
        UUID id = Objects.requireNonNull(choice.groupCategoryId());
        OwnCategory own = store.find(group.id(), id, GroupCategoryStore.Lock.SHARE)
                .orElseThrow(() -> GroupExpenseException.categoryNotFound(id));
        boolean kept = replaced != null && id.equals(replaced.groupCategoryId());
        if (own.archived() && !kept) {
            throw GroupExpenseException.categoryArchived(id);
        }
        return ExpenseCategory.own(own.id(), own.name(), own.icon());
    }

    /**
     * Spaces around it removed, and not one of the names the app knows in either of its languages,
     * compared as the app compares what a person types: case, accents and repeated spaces aside, so
     * "SUPERMERCADO" and "Alimentacao" are taken too. The app also picks the known category itself when
     * its name is typed in the language it shows; this holds for any client and any language. Their
     * uniqueness among the group's active categories is the unique index's to check, which also holds
     * when two members create the same name at once.
     */
    private static String checkedName(String name) {
        String stripped = TypedText.strip(name);
        if (stripped.isEmpty()) {
            throw GroupCategoryException.badRequest("A category needs a name.");
        }
        String typed = comparable(stripped);
        Arrays.stream(KnownExpenseCategory.values())
                .filter(category -> comparable(category.english()).equals(typed)
                        || comparable(category.portuguese()).equals(typed))
                .findFirst()
                .ifPresent(category -> {
                    throw GroupCategoryException.nameKnown(category.key());
                });
        return stripped;
    }

    /** As the frontend's {@code comparable}: no accents, lower case, single spaces. */
    static String comparable(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static OwnCategory named(Supplier<OwnCategory> write) {
        try {
            return write.get();
        } catch (DuplicateKeyException taken) {
            throw GroupCategoryException.nameTaken();
        }
    }
}
