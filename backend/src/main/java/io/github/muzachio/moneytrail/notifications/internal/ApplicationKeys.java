package io.github.muzachio.moneytrail.notifications.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;

/**
 * The app's own key pair (VAPID, RFC 8292). A browser that turns notifications on is given the public
 * key, and its push service then takes only messages signed with the private one.
 */
record ApplicationKeys(ECPublicKey publicKey, ECPrivateKey privateKey) {

    /** ECDSA as JSON web tokens write it (ES256): two numbers of 32 bytes, not Java's usual ASN.1. */
    private static final String ALGORITHM = "SHA256withECDSAinP1363Format";

    /**
     * What the errors call the setting: the secret's name first, which is the one to store. When it is
     * missing, Spring gives its placeholder as the value instead of failing, so only this names it.
     */
    private static final String SETTING = "MONEYTRAIL_PUSH_KEYS (moneytrail.push.keys)";

    /**
     * Reads the pair from the setting {@code moneytrail.push.keys}: the public key, a dot and the
     * private key, both in base64url, as {@code backend/tools/PushKeys.java} writes them. One setting
     * for the two, so that they can never come from different pairs; a pair cut short or put together
     * by hand is refused all the same.
     *
     * <p>No message here says what the setting has: it is a secret.
     */
    static ApplicationKeys parse(String setting) {
        int dot = setting.indexOf('.');
        ApplicationKeys keys;
        try {
            Base64.Decoder decoder = Base64.getUrlDecoder();
            keys = new ApplicationKeys(
                    P256.publicKey(decoder.decode(setting.substring(0, Math.max(dot, 0)))),
                    P256.privateKey(decoder.decode(setting.substring(dot + 1))));
        } catch (IllegalArgumentException notKeys) {
            throw new IllegalStateException(SETTING
                    + " is missing, or is not <public key>.<private key> as backend/tools/PushKeys.java makes them");
        }
        byte[] anything = "a pair signs and verifies".getBytes(StandardCharsets.US_ASCII);
        if (!keys.verifies(anything, keys.sign(anything))) {
            throw new IllegalStateException("The two keys of " + SETTING + " are not a pair");
        }
        return keys;
    }

    /** For where nothing is really sent: a browser there still needs a key to turn notifications on with. */
    static ApplicationKeys generate() {
        KeyPair pair = P256.newKeyPair();
        return new ApplicationKeys((ECPublicKey) pair.getPublic(), (ECPrivateKey) pair.getPrivate());
    }

    /** The public key in base64url, as browsers and push services take it. */
    String publicKeyText() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(P256.bytes(publicKey));
    }

    byte[] sign(byte[] content) {
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initSign(privateKey);
            signature.update(content);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw P256.missingAlgorithm(e);
        }
    }

    boolean verifies(byte[] content, byte[] signed) {
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(content);
            return signature.verify(signed);
        } catch (GeneralSecurityException e) {
            throw P256.missingAlgorithm(e);
        }
    }
}
