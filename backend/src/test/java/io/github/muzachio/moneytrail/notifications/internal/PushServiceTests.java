package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PushServiceTests {

    @ParameterizedTest
    @CsvSource({
        "https://fcm.googleapis.com/fcm/send/abc:def, GOOGLE",
        "https://web.push.apple.com/abc, APPLE",
        "https://updates.push.services.mozilla.com/wpush/v2/abc, MOZILLA",
        "https://wns2-par02p.notify.windows.com/w/?token=abc, MICROSOFT",
        "https://FCM.googleapis.com/fcm/send/abc, GOOGLE",
    })
    void knowsTheAddressesBrowsersGive(URI endpoint, PushService service) {
        assertThat(PushService.of(endpoint)).contains(service);
    }

    /** The app would otherwise send requests wherever it is told to, its own network included. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://fcm.googleapis.com/fcm/send/abc",
                "https://example.com/fcm.googleapis.com",
                "https://fcm.googleapis.com.example.com/abc",
                "https://notfcm.googleapis.com/abc",
                "https://googleapis.com/abc",
                "https://fcm.googleapis.com@example.com/abc",
                "https://example.com#.push.apple.com/abc",
                "https://example.com?.push.apple.com/abc",
                "https://user@web.push.apple.com/abc",
                "https://web.push.apple.com:8443/abc",
                "https://web.push.apple.com/abc#fragment",
                "https://127.0.0.1/abc",
                "https://[::1]/abc",
                "https:///abc",
                "https:abc",
                "/abc",
                "file:///etc/passwd",
            })
    void refusesEveryOtherAddress(URI endpoint) {
        assertThat(PushService.of(endpoint)).isEmpty();
    }

    @Test
    void aLogLineNamesTheMakerAndNothingElse() {
        assertThat(PushService.makerOf(URI.create("https://web.push.apple.com/abc")))
                .isEqualTo("Apple");
        assertThat(PushService.makerOf(URI.create("http://127.0.0.1:8080/abc"))).isEqualTo("an unknown maker");
    }
}
