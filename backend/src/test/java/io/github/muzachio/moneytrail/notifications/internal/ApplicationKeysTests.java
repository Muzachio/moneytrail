package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApplicationKeysTests {

    @Test
    void readsThePairAndGivesBrowsersThePublicKey() {
        ApplicationKeys keys = ApplicationKeys.parse(RfcExample.SENDER_PAIR);

        assertThat(keys.publicKeyText()).isEqualTo(RfcExample.SENDER_PUBLIC_KEY);
    }

    /** The command of docs/deploy.md, whose output becomes the Fly secret. */
    @Test
    void readsWhatTheToolOfTheDeployWrites() throws IOException {
        String java = ProcessHandle.current().info().command().orElseThrow(); // the java running the tests
        Process tool = new ProcessBuilder(java, "tools/PushKeys.java")
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        String line = new String(tool.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).strip();

        assertThat(line).startsWith("MONEYTRAIL_PUSH_KEYS=");
        assertThat(ApplicationKeys.parse(line.substring(line.indexOf('=') + 1)).publicKeyText())
                .hasSize(87);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                ".",
                "not keys",
                RfcExample.SENDER_PUBLIC_KEY,
                RfcExample.SENDER_PUBLIC_KEY + ".",
                "." + RfcExample.SENDER_PRIVATE_KEY,
                RfcExample.SENDER_PRIVATE_KEY + "." + RfcExample.SENDER_PUBLIC_KEY,
                // The example's public key with its last coordinate cut short.
                "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIg." + RfcExample.SENDER_PRIVATE_KEY,
            })
    void refusesWhatIsNotAPairWithoutRepeatingIt(String setting) {
        assertThatThrownBy(() -> ApplicationKeys.parse(setting))
                .isInstanceOf(IllegalStateException.class)
                .hasNoCause()
                .hasMessageStartingWith("MONEYTRAIL_PUSH_KEYS (moneytrail.push.keys) is missing, or is not")
                .message()
                .doesNotContain(RfcExample.SENDER_PRIVATE_KEY);
    }

    /** The public key of one pair with the private key of another: every push service would refuse it. */
    @Test
    void refusesTwoKeysThatAreNotAPair() {
        String another = ApplicationKeys.generate().publicKeyText();

        assertThatThrownBy(() -> ApplicationKeys.parse(another + "." + RfcExample.SENDER_PRIVATE_KEY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The two keys of MONEYTRAIL_PUSH_KEYS (moneytrail.push.keys) are not a pair");
    }

    /** Two numbers of the right length that no private key gives: found when read, not on the first send. */
    @Test
    void refusesAPublicKeyThatIsNotOnTheCurve() {
        byte[] point = Base64.getUrlDecoder().decode(RfcExample.SENDER_PUBLIC_KEY);
        point[64] ^= 1;
        String moved = Base64.getUrlEncoder().withoutPadding().encodeToString(point);

        assertThatThrownBy(() -> ApplicationKeys.parse(moved + "." + RfcExample.SENDER_PRIVATE_KEY))
                .isInstanceOf(IllegalStateException.class);
    }
}
