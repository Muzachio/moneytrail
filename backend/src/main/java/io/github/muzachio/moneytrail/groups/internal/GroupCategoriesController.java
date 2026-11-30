package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.shared.api.GroupCategoriesApi;
import io.github.muzachio.moneytrail.shared.api.model.CategoryIcon;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategory;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategoryList;
import io.github.muzachio.moneytrail.shared.api.model.GroupCategoryUpdate;
import io.github.muzachio.moneytrail.shared.api.model.NewGroupCategory;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** A group's own categories (#132). None of these moves money, so none takes {@code Idempotency-Key}. */
@RestController
class GroupCategoriesController implements GroupCategoriesApi {

    private final GroupCategories categories;

    GroupCategoriesController(GroupCategories categories) {
        this.categories = categories;
    }

    @Override
    public ResponseEntity<GroupCategoryList> listGroupCategories(UUID id) {
        return ResponseEntity.ok(new GroupCategoryList(categories.list(SignedIn.userId(), id).stream()
                .map(GroupCategoriesController::toApi)
                .toList()));
    }

    @Override
    public ResponseEntity<GroupCategory> createGroupCategory(UUID id, NewGroupCategory newGroupCategory) {
        OwnCategory created = categories.create(
                SignedIn.userId(), id, newGroupCategory.getName(), iconOf(newGroupCategory.getIcon()));
        return ResponseEntity.status(HttpStatus.CREATED).body(toApi(created));
    }

    @Override
    public ResponseEntity<GroupCategory> updateGroupCategory(
            UUID id, UUID categoryId, GroupCategoryUpdate groupCategoryUpdate) {
        OwnCategory changed = categories.update(
                SignedIn.userId(),
                id,
                categoryId,
                groupCategoryUpdate.getName(),
                iconOf(groupCategoryUpdate.getIcon()),
                groupCategoryUpdate.getArchived());
        return ResponseEntity.ok(toApi(changed));
    }

    private static @Nullable String iconOf(@Nullable CategoryIcon icon) {
        return icon == null ? null : icon.getValue();
    }

    private static GroupCategory toApi(OwnCategory category) {
        return new GroupCategory(
                category.id(), category.name(), CategoryIcon.fromValue(category.icon()), category.archived());
    }
}
