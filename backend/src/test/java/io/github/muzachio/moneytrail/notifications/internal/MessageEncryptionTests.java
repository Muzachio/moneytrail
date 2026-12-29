package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class MessageEncryptionTests {

    private static final Base64.Decoder BASE64 = Base64.getUrlDecoder();

    @Test
    void encryptsTheExampleOfTheRfcToTheSameBytes() {
        KeyPair messageKeys = new KeyPair(
                P256.publicKey(BASE64.decode(RfcExample.SENDER_PUBLIC_KEY)),
                P256.privateKey(BASE64.decode(RfcExample.SENDER_PRIVATE_KEY)));

        byte[] body = MessageEncryption.encrypt(
                RfcExample.MESSAGE.getBytes(StandardCharsets.UTF_8),
                new DeviceKeys(RfcExample.DEVICE_PUBLIC_KEY, RfcExample.DEVICE_SECRET),
                messageKeys,
                BASE64.decode(RfcExample.SALT));

        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(body)).isEqualTo(RfcExample.BODY);
    }

    @Test
    void onlyTheDeviceItIsForReadsIt() throws GeneralSecurityException {
        TestDevice phone = new TestDevice();
        TestDevice another = new TestDevice();

        byte[] body = MessageEncryption.encrypt("Olá".getBytes(StandardCharsets.UTF_8), phone.keys());

        assertThat(phone.decrypt(body)).asString(StandardCharsets.UTF_8).isEqualTo("Olá");
        assertThatThrownBy(() -> another.decrypt(body)).isInstanceOf(GeneralSecurityException.class);
    }

    /** With a key and a nonce used twice, someone holding both messages could work out their texts. */
    @Test
    void theSameMessageIsNeverEncryptedTheSameWayTwice() {
        DeviceKeys phone = new TestDevice().keys();
        byte[] message = "Same".getBytes(StandardCharsets.UTF_8);

        byte[] first = MessageEncryption.encrypt(message, phone);
        byte[] second = MessageEncryption.encrypt(message, phone);

        assertThat(saltOf(first)).isNotEqualTo(saltOf(second));
        assertThat(senderKeyOf(first)).isNotEqualTo(senderKeyOf(second));
    }

    /** The most a push service must take is 4096 bytes (RFC 8030, section 7.2). */
    @Test
    void theLongestMessageFillsWhatAPushServiceTakes() {
        DeviceKeys phone = new TestDevice().keys();

        assertThat(MessageEncryption.encrypt(new byte[MessageEncryption.MAX_MESSAGE_LENGTH], phone))
                .hasSize(4096);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> MessageEncryption.encrypt(new byte[MessageEncryption.MAX_MESSAGE_LENGTH + 1], phone));
    }

    private static String saltOf(byte[] body) {
        return new String(body, 0, 16, StandardCharsets.ISO_8859_1);
    }

    private static String senderKeyOf(byte[] body) {
        return new String(body, 21, P256.PUBLIC_KEY_LENGTH, StandardCharsets.ISO_8859_1);
    }
}
