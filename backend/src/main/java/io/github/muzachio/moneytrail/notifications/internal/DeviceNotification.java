package io.github.muzachio.moneytrail.notifications.internal;

import java.time.Instant;
import java.util.UUID;

/**
 * A notification on its way to one device, which the outbox keeps until it is sent. It names the
 * device by its id: the address and the keys stay in {@code push_subscriptions}, so they are deleted
 * with it, and a device that changed hands meanwhile is no longer the person's.
 */
record DeviceNotification(
        UUID deviceId, UUID userId, String topic, String path, String title, String body, Instant requestedAt) {

    /** Without the text: Spring and Spring Modulith print events when they log what they do with them. */
    @Override
    public String toString() {
        return "DeviceNotification[deviceId=" + deviceId + "]";
    }
}
