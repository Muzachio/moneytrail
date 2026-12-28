package io.github.muzachio.moneytrail.notifications.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends each {@link DeviceNotification} through the outbox (ADR-0014, ADR-0022). A send that fails
 * throws, which leaves that device's publication for the hourly resubmission of shared.events; the
 * person's other devices have publications of their own. A notification that was taken and is sent
 * again all the same, because its publication was not completed, replaces itself on the device.
 */
@Component
class DeviceNotificationListener {

    /**
     * What a notification is worth waiting for: the push service drops one its device was off for so
     * long, and one that could not be sent by then is given up. It is about today, and what it says is
     * in the app; without an end, one that can never be sent would be retried every hour for good.
     */
    static final Duration LIFETIME = Duration.ofDays(1);

    private static final Logger log = LoggerFactory.getLogger(DeviceNotificationListener.class);

    private final DeviceStore devices;
    private final PushSender sender;

    DeviceNotificationListener(DeviceStore devices, PushSender sender) {
        this.devices = devices;
        this.sender = sender;
    }

    /**
     * An {@code @ApplicationModuleListener} without its transaction, which would hold a database
     * connection, of the few there are, for as long as the push service takes to answer. Turning the
     * transaction off with its {@code propagation} is not enough: Spring then still keeps the first
     * query's connection until the method ends. The two queries here need nothing in common.
     */
    @Async
    @TransactionalEventListener
    public void on(DeviceNotification notification) {
        Duration left =
                Duration.between(Instant.now(), notification.requestedAt().plus(LIFETIME));
        if (!left.isPositive()) {
            log.warn("Gave up on a notification that could not be sent in {}", LIFETIME);
            return;
        }
        Optional<Device> device = devices.find(notification.userId(), notification.deviceId());
        if (device.isEmpty()) {
            // Turned off, or someone else's, since the notification was asked for.
            return;
        }
        PushMessage message = new PushMessage(
                notification.title(),
                notification.body(),
                notification.topic(),
                notification.path(),
                device.get().language().getValue());
        switch (sender.send(device.get(), message, left)) {
            case ACCEPTED -> {}
            case DEVICE_GONE -> devices.delete(notification.userId(), notification.deviceId());
        }
    }
}
