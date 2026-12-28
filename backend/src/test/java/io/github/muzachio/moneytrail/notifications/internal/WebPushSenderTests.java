package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.muzachio.moneytrail.notifications.internal.ApplicationTokensTests.Authorization;
import io.github.muzachio.moneytrail.notifications.internal.PushSender.Outcome;
import io.github.muzachio.moneytrail.notifications.internal.PushServiceDouble.Received;
import io.github.muzachio.moneytrail.shared.api.model.Language;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The request a push service gets (RFC 8030), and what each of its answers means. */
class WebPushSenderTests {

    private static final Duration AN_HOUR = Duration.ofHours(1);
    private static final PushMessage MESSAGE = new PushMessage(
            "Alimentação: 80%",
            "Já gastaste 80% do orçamento de dezembro.",
            "budget/0197f0a0-0000-7000-8000-000000000001/2026-12/80",
            "/budgets",
            "pt-PT");

    private final JsonMapper json = JsonMapper.builder().build();
    private final ApplicationKeys keys = ApplicationKeys.generate();
    private final PushServiceDouble pushService = new PushServiceDouble();
    private final WebPushSender sender = new WebPushSender(
            new ApplicationTokens(keys, "https://example.com/who-runs-this", json, InstantSource.system()), json);
    private final TestDevice phone = new TestDevice();

    @AfterEach
    void stop() {
        sender.close();
        pushService.close();
    }

    @Test
    void sendsTheMessageToTheDevicesAddressEncryptedForItAndSignedByTheApp() throws GeneralSecurityException {
        Outcome outcome = sender.send(deviceAt("phone"), MESSAGE, AN_HOUR);

        assertThat(outcome).isEqualTo(Outcome.ACCEPTED);
        assertThat(pushService.received()).hasSize(1);
        Received request = pushService.received().getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/send/phone");
        assertThat(request.header("Content-Encoding")).isEqualTo("aes128gcm");
        assertThat(request.header("TTL")).isEqualTo("3600");

        Authorization authorization = Authorization.read(request.header("Authorization"));
        assertThat(authorization.publicKey()).isEqualTo(keys.publicKeyText());
        assertThat(keys.verifies(authorization.signedContent(), authorization.signature()))
                .as("signed with the app's key")
                .isTrue();

        assertThat(json.readValue(phone.decrypt(request.body()), new TypeReference<Map<String, String>>() {}))
                .isEqualTo(Map.of(
                        "title", "Alimentação: 80%",
                        "body", "Já gastaste 80% do orçamento de dezembro.",
                        "tag", "budget/0197f0a0-0000-7000-8000-000000000001/2026-12/80",
                        "path", "/budgets",
                        "language", "pt-PT"));
    }

    /** At most 32 base64url characters, the same for the same tag; the service must not read the tag. */
    @Test
    void theTopicReplacesTheSameNotificationAndNoOther() {
        PushMessage atTheLimit = new PushMessage(
                "Alimentação: 100%",
                "Gastaste o orçamento de dezembro.",
                "budget/0197f0a0-0000-7000-8000-000000000001/2026-12/100",
                "/budgets",
                "pt-PT");

        sender.send(deviceAt("phone"), MESSAGE, AN_HOUR);
        sender.send(deviceAt("phone"), MESSAGE, AN_HOUR);
        sender.send(deviceAt("phone"), atTheLimit, AN_HOUR);

        assertThat(pushService.received())
                .extracting(request -> request.header("Topic"))
                .allSatisfy(topic -> assertThat(topic).matches("[A-Za-z0-9_-]{32}"))
                .satisfies(topics -> {
                    assertThat(topics.get(1)).isEqualTo(topics.getFirst());
                    assertThat(topics.get(2)).isNotEqualTo(topics.getFirst());
                });
    }

    /** Less than a second left: Apple refuses a time to live of 0. */
    @Test
    void theTimeToLiveIsNeverZero() {
        sender.send(deviceAt("phone"), MESSAGE, Duration.ofMillis(300));

        assertThat(pushService.received().getFirst().header("TTL")).isEqualTo("1");
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201, 202})
    void aMessageThatWasTakenIsDone(int status) {
        pushService.answer("phone", status);

        assertThat(sender.send(deviceAt("phone"), MESSAGE, AN_HOUR)).isEqualTo(Outcome.ACCEPTED);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 410})
    void aDeviceThatNoLongerExistsIsGone(int status) {
        pushService.answer("phone", status);

        assertThat(sender.send(deviceAt("phone"), MESSAGE, AN_HOUR)).isEqualTo(Outcome.DEVICE_GONE);
    }

    /** A redirect too: it is not followed, since only the first address was checked. */
    @ParameterizedTest
    @ValueSource(ints = {301, 307, 400, 401, 403, 413, 429, 500, 503})
    void everyOtherAnswerThrowsWithoutNamingTheDevice(int status) {
        pushService.answer("phone", status);

        assertThatThrownBy(() -> sender.send(deviceAt("phone"), MESSAGE, AN_HOUR))
                .isInstanceOf(PushFailedException.class)
                .hasMessage("The push service of an unknown maker answered " + status)
                .hasNoCause();
        assertThat(pushService.received()).as("no second request").hasSize(1);
    }

    @Test
    void aPushServiceThatCannotBeReachedThrowsWithoutNamingTheDevice() {
        Device device = deviceAt("phone");
        pushService.close();

        assertThatThrownBy(() -> sender.send(device, MESSAGE, AN_HOUR))
                .isInstanceOf(PushFailedException.class)
                .hasMessage("The push service of an unknown maker did not answer (ConnectException)")
                .hasNoCause();
    }

    private Device deviceAt(String name) {
        return new Device(UUID.randomUUID(), pushService.addressOf(name), phone.keys(), Language.PT_PT);
    }
}
