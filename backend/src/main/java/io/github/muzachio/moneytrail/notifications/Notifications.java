package io.github.muzachio.moneytrail.notifications;

import java.util.UUID;

/**
 * Sends notifications to a person's devices (ADR-0022): each phone or computer where they turned them
 * on shows it, with the app closed too.
 */
public interface Notifications {

    /**
     * Sends the notification to every device the person has turned on, in the language the app has
     * there. With none, it does nothing.
     *
     * <p>It runs in the caller's transaction, the one that writes why the notification is sent, and
     * refuses to run outside one: nothing leaves before that transaction commits, and nothing leaves
     * if it rolls back. Each device is then a publication of its own in the outbox, so one that fails
     * is retried alone, within the hour and for a day at most.
     */
    void send(UUID userId, Notification notification);
}
