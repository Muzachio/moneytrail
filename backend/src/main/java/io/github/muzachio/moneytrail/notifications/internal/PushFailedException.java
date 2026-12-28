package io.github.muzachio.moneytrail.notifications.internal;

/**
 * A message was not taken. The outbox logs and keeps this exception's message, so it says whose push
 * service failed and how, never the device's address; for the same reason it has no cause, whose
 * message is not the app's to choose.
 */
final class PushFailedException extends RuntimeException {

    PushFailedException(String message) {
        super(message);
    }
}
