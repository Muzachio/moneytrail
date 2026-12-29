package io.github.muzachio.moneytrail.notifications.internal;

import java.security.interfaces.ECPublicKey;
import java.util.Base64;

/**
 * What a message for one device is encrypted with (RFC 8291), in base64url as its browser gives it.
 *
 * @param p256dh the device's public key
 * @param auth the secret the device shares with the app, which the push service never sees
 */
record DeviceKeys(String p256dh, String auth) {

    private static final int AUTH_LENGTH = 16;

    /** Refuses, with {@link IllegalArgumentException}, keys that no message could be encrypted with. */
    DeviceKeys {
        P256.publicKey(decode(p256dh));
        if (decode(auth).length != AUTH_LENGTH) {
            throw new IllegalArgumentException("Not a secret of " + AUTH_LENGTH + " bytes");
        }
    }

    ECPublicKey publicKey() {
        return P256.publicKey(decode(p256dh));
    }

    byte[] secret() {
        return decode(auth);
    }

    private static byte[] decode(String text) {
        return Base64.getUrlDecoder().decode(text);
    }
}
