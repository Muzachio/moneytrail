package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.shared.DomainException;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The codes are listed in api/openapi.yaml (NotificationDeviceNotFound, PushServiceNotSupported,
 * BadRequest). No message repeats the address or the keys it refuses.
 */
final class NotificationException extends DomainException {

    private NotificationException(HttpStatus status, String code, String message) {
        super(status, code, message);
    }

    /** Also for another user's device, so that whether it exists is not revealed. */
    static NotificationException deviceNotFound(UUID id) {
        return new NotificationException(
                HttpStatus.NOT_FOUND, "notification_device_not_found", "There is no device " + id + ".");
    }

    static NotificationException pushServiceNotSupported() {
        return new NotificationException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "push_service_not_supported",
                "Notifications go only through the push services of Google, Apple, Mozilla and Microsoft.");
    }

    // The same code as the schema rules' failures: the length is right, but it is no key.
    static NotificationException badKeys() {
        return new NotificationException(
                HttpStatus.BAD_REQUEST, "bad_request", "No message can be encrypted with these keys.");
    }
}
