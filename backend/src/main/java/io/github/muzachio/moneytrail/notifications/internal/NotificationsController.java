package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.identity.SignedIn;
import io.github.muzachio.moneytrail.shared.api.NotificationsApi;
import io.github.muzachio.moneytrail.shared.api.model.NewNotificationDevice;
import io.github.muzachio.moneytrail.shared.api.model.NotificationDevice;
import io.github.muzachio.moneytrail.shared.api.model.NotificationKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class NotificationsController implements NotificationsApi {

    private final ApplicationKeys keys;
    private final Devices devices;

    NotificationsController(ApplicationKeys keys, Devices devices) {
        this.keys = keys;
        this.devices = devices;
    }

    @Override
    public ResponseEntity<NotificationKey> getNotificationKey() {
        return ResponseEntity.ok(new NotificationKey(keys.publicKeyText()));
    }

    @Override
    public ResponseEntity<NotificationDevice> registerNotificationDevice(NewNotificationDevice device) {
        UUID id = devices.turnOn(
                SignedIn.userId(),
                device.getEndpoint(),
                device.getKeys().getP256dh(),
                device.getKeys().getAuth(),
                device.getLanguage());
        return ResponseEntity.ok(new NotificationDevice(id));
    }

    @Override
    public ResponseEntity<Void> removeNotificationDevice(UUID id) {
        devices.turnOff(SignedIn.userId(), id);
        return ResponseEntity.noContent().build();
    }
}
