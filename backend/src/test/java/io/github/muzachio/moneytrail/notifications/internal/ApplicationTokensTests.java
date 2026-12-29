package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The Authorization header of RFC 8292, as a push service checks it. */
class ApplicationTokensTests {

    private static final URI IPHONE = URI.create("https://web.push.apple.com/an-iphone");
    private static final URI ANDROID = URI.create("https://fcm.googleapis.com/fcm/send/an-android");
    private static final String CONTACT = "https://example.com/who-runs-this";

    private final ApplicationKeys keys = ApplicationKeys.generate();
    private Instant now = Instant.parse("2026-12-28T10:00:00Z");
    private final ApplicationTokens tokens =
            new ApplicationTokens(keys, CONTACT, JsonMapper.builder().build(), () -> now);

    @Test
    void saysWhoSendsToWhichPushServiceAndUntilWhenSignedWithTheAppsKey() {
        Authorization authorization = Authorization.read(tokens.authorization(IPHONE));

        assertThat(authorization.publicKey()).isEqualTo(keys.publicKeyText());
        assertThat(authorization.header()).isEqualTo("""
                {"typ":"JWT","alg":"ES256"}""");
        assertThat(JsonPath.<String>read(authorization.claims(), "$.aud"))
                .as("the push service only, not the device")
                .isEqualTo("https://web.push.apple.com");
        assertThat(JsonPath.<String>read(authorization.claims(), "$.sub")).isEqualTo(CONTACT);
        assertThat(expiryOf(authorization)).isEqualTo(Instant.parse("2026-12-28T22:00:00Z"));
        assertThat(keys.verifies(authorization.signedContent(), authorization.signature()))
                .isTrue();
    }

    /** Apple refuses an app that makes a new token more than once an hour. */
    @Test
    void usesATokenAgainUntilAnHourBeforeItEnds() {
        String first = tokens.authorization(IPHONE);

        now = now.plus(Duration.ofHours(11)).minusSeconds(1);
        assertThat(tokens.authorization(IPHONE)).isEqualTo(first);

        now = now.plusSeconds(1);
        String second = tokens.authorization(IPHONE);
        assertThat(second).isNotEqualTo(first);
        assertThat(expiryOf(Authorization.read(second))).isEqualTo(now.plus(Duration.ofHours(12)));
    }

    @Test
    void eachPushServiceGetsATokenOfItsOwn() {
        String apple = tokens.authorization(IPHONE);
        String google = tokens.authorization(ANDROID);

        assertThat(JsonPath.<String>read(Authorization.read(google).claims(), "$.aud"))
                .isEqualTo("https://fcm.googleapis.com");
        assertThat(tokens.authorization(IPHONE)).isEqualTo(apple);
    }

    private static Instant expiryOf(Authorization authorization) {
        Number expiry = JsonPath.read(authorization.claims(), "$.exp");
        return Instant.ofEpochSecond(expiry.longValue());
    }

    /** {@code vapid t=<header>.<claims>.<signature>, k=<public key>}. */
    record Authorization(List<String> token, String publicKey) {

        static Authorization read(String header) {
            assertThat(header).matches("vapid t=[\\w-]+\\.[\\w-]+\\.[\\w-]+, k=[\\w-]+");
            int key = header.indexOf(", k=");
            return new Authorization(
                    List.of(header.substring("vapid t=".length(), key).split("\\.", -1)), header.substring(key + 4));
        }

        String header() {
            return decoded(token.getFirst());
        }

        String claims() {
            return decoded(token.get(1));
        }

        byte[] signedContent() {
            return (token.getFirst() + "." + token.get(1)).getBytes(StandardCharsets.US_ASCII);
        }

        byte[] signature() {
            return Base64.getUrlDecoder().decode(token.get(2));
        }

        private static String decoded(String part) {
            return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
        }
    }
}
