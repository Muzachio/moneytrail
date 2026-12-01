package io.github.muzachio.moneytrail.groups.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The codes are listed in api/openapi.yaml (GroupCategoryNotFound, GroupCategoryConflict, BadRequest). */
final class GroupCategoryException extends DomainException {

    private GroupCategoryException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for a category of another group, even one of the user's: whether it exists elsewhere is not revealed. */
    static GroupCategoryException notFound(UUID categoryId) {
        return new GroupCategoryException(
                HttpStatus.NOT_FOUND,
                "group_category_not_found",
                "There is no category " + categoryId + " in the group.");
    }

    static GroupCategoryException nameTaken() {
        return new GroupCategoryException(
                HttpStatus.CONFLICT,
                "group_category_name_taken",
                "Another category of this group already has this name.");
    }

    /** The name the person typed is not repeated in the message: it is theirs, and a log could keep it. */
    static GroupCategoryException nameKnown(String key) {
        return new GroupCategoryException(
                HttpStatus.CONFLICT,
                "group_category_name_known",
                "The app already knows this category (" + key + "): pick it instead.");
    }

    // The same code as the schema rules' failures (api/openapi.yaml, BadRequest).
    static GroupCategoryException badRequest(String message) {
        return new GroupCategoryException(HttpStatus.BAD_REQUEST, "bad_request", message);
    }
}
