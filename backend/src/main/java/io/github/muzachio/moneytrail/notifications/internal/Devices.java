package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.shared.api.model.Language;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Turning notifications on and off for a device, from the device itself. */
@Service
@Transactional
class Devices {

    private final DeviceStore store;

    Devices(DeviceStore store) {
        this.store = store;
    }

    /** Adds the device or updates it, and returns its id: the same one each time for the same browser. */
    UUID turnOn(UUID userId, String endpoint, String p256dh, String auth, Language language) {
        return store.save(userId, addressOf(endpoint), keysOf(p256dh, auth), language);
    }

    void turnOff(UUID userId, UUID id) {
        if (!store.delete(userId, id)) {
            throw NotificationException.deviceNotFound(id);
        }
    }

    private static URI addressOf(String endpoint) {
        URI address;
        try {
            address = new URI(endpoint);
        } catch (URISyntaxException notAnAddress) {
            throw NotificationException.pushServiceNotSupported();
        }
        if (PushService.of(address).isEmpty()) {
            throw NotificationException.pushServiceNotSupported();
        }
        return address;
    }

    private static DeviceKeys keysOf(String p256dh, String auth) {
        try {
            return new DeviceKeys(p256dh, auth);
        } catch (IllegalArgumentException notKeys) {
            throw NotificationException.badKeys();
        }
    }
}
