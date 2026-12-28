package io.github.muzachio.moneytrail.notifications.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A device as a browser makes one: a key pair and a secret of its own, and the browser's half of the
 * encryption (RFC 8291). It derives the keys with plain HMACs, as the RFC writes them out, rather than
 * with the code under test.
 */
final class TestDevice {

    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    private final KeyPair pair = P256.newKeyPair();
    private final byte[] secret = Arrays.copyOf(UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII), 16);

    String p256dh() {
        return BASE64.encodeToString(P256.bytes((ECPublicKey) pair.getPublic()));
    }

    String auth() {
        return BASE64.encodeToString(secret);
    }

    DeviceKeys keys() {
        return new DeviceKeys(p256dh(), auth());
    }

    /** What the browser hands to the service worker, or an exception if the message is not for it. */
    byte[] decrypt(byte[] body) throws GeneralSecurityException {
        ByteBuffer message = ByteBuffer.wrap(body);
        byte[] salt = take(message, 16);
        int recordSize = message.getInt();
        byte[] senderKey = take(message, Byte.toUnsignedInt(message.get()));
        byte[] encrypted = take(message, message.remaining());
        if (encrypted.length > recordSize) {
            throw new GeneralSecurityException("More than one record");
        }

        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(pair.getPrivate());
        agreement.doPhase(P256.publicKey(senderKey), true);
        byte[] shared = hmac(hmac(secret, agreement.generateSecret()), keyInfo(senderKey));
        byte[] extracted = hmac(salt, shared);
        byte[] key = Arrays.copyOf(hmac(extracted, info("Content-Encoding: aes128gcm\0")), 16);
        byte[] nonce = Arrays.copyOf(hmac(extracted, info("Content-Encoding: nonce\0")), 12);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        byte[] padded = cipher.doFinal(encrypted);
        if (padded[padded.length - 1] != 2) {
            throw new GeneralSecurityException("Not the delimiter of a last record");
        }
        return Arrays.copyOf(padded, padded.length - 1);
    }

    private byte[] keyInfo(byte[] senderKey) {
        byte[] prefix = "WebPush: info\0".getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(prefix.length + 2 * P256.PUBLIC_KEY_LENGTH + 1)
                .put(prefix)
                .put(P256.bytes((ECPublicKey) pair.getPublic()))
                .put(senderKey)
                .put((byte) 1)
                .array();
    }

    private static byte[] info(String label) {
        return (label + "\1").getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] hmac(byte[] key, byte[] content) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(content);
    }

    private static byte[] take(ByteBuffer from, int length) {
        byte[] bytes = new byte[length];
        from.get(bytes);
        return bytes;
    }
}
