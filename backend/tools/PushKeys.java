// Makes the app's key pair for notifications (VAPID, ADR-0022) and writes it as the Fly secret the app
// reads it from. Meant for a pipe, so that the private key is never shown or typed (docs/deploy.md):
//
//   java backend/tools/PushKeys.java | flyctl secrets import --app moneytrail-api --stage
//
// Run it once: with a new pair, no device gets notifications until the app is opened on it again.

import java.math.BigInteger;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

void main() throws Exception {
    var generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(new ECGenParameterSpec("secp256r1"));
    var pair = generator.generateKeyPair();
    var point = ((ECPublicKey) pair.getPublic()).getW();

    var publicKey = new byte[65];
    publicKey[0] = 4; // an uncompressed point: its two coordinates follow
    write(point.getAffineX(), publicKey, 1);
    write(point.getAffineY(), publicKey, 33);
    var privateKey = new byte[32];
    write(((ECPrivateKey) pair.getPrivate()).getS(), privateKey, 0);

    var base64 = Base64.getUrlEncoder().withoutPadding();
    IO.println("MONEYTRAIL_PUSH_KEYS=" + base64.encodeToString(publicKey) + "." + base64.encodeToString(privateKey));
}

/** As 32 bytes, with the leading zeros that BigInteger drops and without the sign it may add. */
void write(BigInteger number, byte[] target, int offset) {
    var bytes = number.toByteArray();
    var length = Math.min(bytes.length, 32);
    System.arraycopy(bytes, bytes.length - length, target, offset + 32 - length, length);
}
