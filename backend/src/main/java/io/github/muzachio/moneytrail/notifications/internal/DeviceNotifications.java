package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.notifications.Notifications;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Publishes one event per device, each of which {@link DeviceNotificationListener} sends. */
@Service
class DeviceNotifications implements Notifications {

    private final DeviceStore devices;
    private final ApplicationEventPublisher events;

    DeviceNotifications(DeviceStore devices, ApplicationEventPublisher events) {
        this.devices = devices;
        this.events = events;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(UUID userId, Notification notification) {
        Instant now = Instant.now();
        for (Device device : devices.of(userId)) {
            Notification.Text text = switch (device.language()) {
                case EN -> notification.english();
                case PT_PT -> notification.portuguese();
            };
            events.publishEvent(new DeviceNotification(
                    device.id(), userId, notification.topic(), notification.path(), text.title(), text.body(), now));
        }
    }
}
