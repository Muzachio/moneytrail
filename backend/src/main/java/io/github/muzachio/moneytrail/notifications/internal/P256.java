package io.github.muzachio.moneytrail.notifications.internal;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/**
 * The keys of P-256, the one curve Web Push uses, as the bytes they travel in: a public key is an
 * uncompressed point (a 4, then its two coordinates) and a private key a number of 32 bytes. Java's
 * own encodings wrap both in ASN.1, which no browser reads.
 */
final class P256 {

    static final int PUBLIC_KEY_LENGTH = 65;
    static final int PRIVATE_KEY_LENGTH = 32;

    private static final int COORDINATE_LENGTH = 32;
    private static final byte UNCOMPRESSED = 4;
    private static final ECParameterSpec CURVE = curve();

    private P256() {}

    static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(CURVE);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw missingAlgorithm(e);
        }
    }

    /** Reads a public key; {@link IllegalArgumentException} if the bytes are not a point of the curve. */
    static ECPublicKey publicKey(byte[] bytes) {
        if (bytes.length != PUBLIC_KEY_LENGTH || bytes[0] != UNCOMPRESSED) {
            throw new IllegalArgumentException("Not an uncompressed P-256 point");
        }
        ECPoint point = new ECPoint(
                new BigInteger(1, Arrays.copyOfRange(bytes, 1, 1 + COORDINATE_LENGTH)),
                new BigInteger(1, Arrays.copyOfRange(bytes, 1 + COORDINATE_LENGTH, PUBLIC_KEY_LENGTH)));
        // Java makes a key of any two numbers, and only refuses them once the key is used.
        if (!isOnTheCurve(point)) {
            throw new IllegalArgumentException("Not a point of P-256");
        }
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, CURVE));
        } catch (GeneralSecurityException e) {
            throw missingAlgorithm(e);
        }
    }

    /** Reads a private key; {@link IllegalArgumentException} if the bytes are not one of the curve. */
    static ECPrivateKey privateKey(byte[] bytes) {
        BigInteger number = new BigInteger(1, bytes);
        if (bytes.length != PRIVATE_KEY_LENGTH || number.signum() == 0 || number.compareTo(CURVE.getOrder()) >= 0) {
            throw new IllegalArgumentException("Not a P-256 private key");
        }
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(number, CURVE));
        } catch (GeneralSecurityException e) {
            throw missingAlgorithm(e);
        }
    }

    static byte[] bytes(ECPublicKey key) {
        byte[] bytes = new byte[PUBLIC_KEY_LENGTH];
        bytes[0] = UNCOMPRESSED;
        write(key.getW().getAffineX(), bytes, 1);
        write(key.getW().getAffineY(), bytes, 1 + COORDINATE_LENGTH);
        return bytes;
    }

    /** {@link BigInteger} drops leading zeros and may add one for the sign; the format has neither. */
    private static void write(BigInteger coordinate, byte[] target, int offset) {
        byte[] number = coordinate.toByteArray();
        int length = Math.min(number.length, COORDINATE_LENGTH);
        System.arraycopy(number, number.length - length, target, offset + COORDINATE_LENGTH - length, length);
    }

    /** Whether y² = x³ + ax + b, in the curve's field. */
    private static boolean isOnTheCurve(ECPoint point) {
        BigInteger p = ((ECFieldFp) CURVE.getCurve().getField()).getP();
        BigInteger x = point.getAffineX();
        BigInteger y = point.getAffineY();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
            return false;
        }
        BigInteger right = x.multiply(x)
                .add(CURVE.getCurve().getA())
                .multiply(x)
                .add(CURVE.getCurve().getB())
                .mod(p);
        return y.multiply(y).mod(p).equals(right);
    }

    private static ECParameterSpec curve() {
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw missingAlgorithm(e);
        }
    }

    /** Every Java the app runs on has these algorithms, so a missing one is no case to handle. */
    static IllegalStateException missingAlgorithm(GeneralSecurityException cause) {
        return new IllegalStateException("This Java cannot do Web Push's cryptography", cause);
    }
}
