package io.github.muzachio.moneytrail.notifications.internal;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import javax.crypto.Cipher;
import javax.crypto.KDF;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts a message for one device, so that the push service that carries it cannot read it: Web
 * Push's message encryption (RFC 8291), in one record of the {@code aes128gcm} encoding (RFC 8188).
 * Each message gets a key pair and a salt of its own. The device works out the same secret from its
 * private key and the message's public key, which travels in front of the message.
 */
final class MessageEncryption {

    /** What fits in a push service's 4096 bytes with the header, the delimiter and the tag (RFC 8291, section 4). */
    static final int MAX_MESSAGE_LENGTH = 3993;

    static final int SALT_LENGTH = 16;

    private static final int RECORD_SIZE = 4096;
    private static final int SECRET_LENGTH = 32;
    private static final int KEY_LENGTH = 16;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;

    /** Ends the message in its last record, which here is the only one. */
    private static final byte LAST_RECORD = 2;

    private static final SecureRandom RANDOM = new SecureRandom();

    private MessageEncryption() {}

    static byte[] encrypt(byte[] message, DeviceKeys device) {
        byte[] salt = new byte[SALT_LENGTH];
        RANDOM.nextBytes(salt);
        return encrypt(message, device, P256.newKeyPair(), salt);
    }

    /** With the message's key pair and salt given, for the RFC's own example: they must never repeat. */
    static byte[] encrypt(byte[] message, DeviceKeys device, KeyPair messageKeys, byte[] salt) {
        if (message.length > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("A push message has at most " + MAX_MESSAGE_LENGTH + " bytes");
        }
        try {
            byte[] devicePublicKey = P256.bytes(device.publicKey());
            byte[] messagePublicKey = P256.bytes((ECPublicKey) messageKeys.getPublic());

            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(messageKeys.getPrivate());
            agreement.doPhase(device.publicKey(), true);
            byte[] secret = hkdf(
                    device.secret(),
                    agreement.generateSecret(),
                    concat(ascii("WebPush: info\0"), devicePublicKey, messagePublicKey),
                    SECRET_LENGTH);

            byte[] key = hkdf(salt, secret, ascii("Content-Encoding: aes128gcm\0"), KEY_LENGTH);
            byte[] nonce = hkdf(salt, secret, ascii("Content-Encoding: nonce\0"), NONCE_LENGTH);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(concat(message, new byte[] {LAST_RECORD}));

            byte[] recordSize =
                    ByteBuffer.allocate(Integer.BYTES).putInt(RECORD_SIZE).array();
            return concat(salt, recordSize, new byte[] {(byte) messagePublicKey.length}, messagePublicKey, encrypted);
        } catch (GeneralSecurityException e) {
            throw P256.missingAlgorithm(e);
        }
    }

    private static byte[] hkdf(byte[] salt, byte[] input, byte[] info, int length) throws GeneralSecurityException {
        return KDF.getInstance("HKDF-SHA256")
                .deriveData(HKDFParameterSpec.ofExtract()
                        .addIKM(input)
                        .addSalt(salt)
                        .thenExpand(info, length));
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            whole.writeBytes(part);
        }
        return whole.toByteArray();
    }
}
