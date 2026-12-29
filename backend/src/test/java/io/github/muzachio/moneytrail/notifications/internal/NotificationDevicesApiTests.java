package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.notifications.Notifications;
import io.github.muzachio.moneytrail.shared.api.model.Language;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** /v1/notifications (ADR-0022): the app's key, and turning notifications on and off for a device. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationDevicesApiTests extends PostgresIntegrationTest {

    private static final String DEVICES = "/v1/notifications/devices";

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private DeviceStore devices;

    @Autowired
    private Notifications notifications;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    private final TestDevice phone = new TestDevice();
    private final String address = "https://web.push.apple.com/" + UUID.randomUUID();
    private UUID ana;
    private UUID bea;

    @BeforeEach
    void twoPeople() {
        ana = newUser("Ana");
        bea = newUser("Bea");
    }

    @Test
    void givesTheKeyABrowserAsksForNotificationsWith() {
        MvcTestResult answer = mvc.get()
                .uri("/v1/notifications/key")
                .with(user(ana.toString()))
                .exchange();

        assertThat(answer).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
        byte[] key = Base64.getUrlDecoder().decode(read(answer, "$.publicKey"));
        assertThat(P256.bytes(P256.publicKey(key))).as("a point of the curve").isEqualTo(key);
    }

    @Test
    void turnsNotificationsOnForADevice() {
        MvcTestResult answer = turnOn(ana, address, phone.p256dh(), phone.auth(), "pt-PT");

        assertThat(answer).hasStatusOk();
        assertThat(devices.of(ana))
                .containsExactly(new Device(idOf(answer), URI.create(address), phone.keys(), Language.PT_PT));
        assertThat(bodyOf(answer)).as("only the id").isEqualTo("{\"id\":\"" + idOf(answer) + "\"}");
    }

    /** The app does it every time it opens, and a browser may give new keys or the app a new language. */
    @Test
    void turningThemOnAgainUpdatesTheSameDevice() {
        UUID id = idOf(turnOn(ana, address, phone.p256dh(), phone.auth(), "pt-PT"));
        TestDevice renewed = new TestDevice();

        UUID again = idOf(turnOn(ana, address, renewed.p256dh(), renewed.auth(), "en"));

        assertThat(again).isEqualTo(id);
        assertThat(devices.of(ana)).containsExactly(new Device(id, URI.create(address), renewed.keys(), Language.EN));
    }

    /** A shared computer: whoever is signed in there now must not get the last person's notifications. */
    @Test
    void aDeviceIsOfWhoeverTurnedThemOnThereLast() {
        UUID id = idOf(turnOn(ana, address, phone.p256dh(), phone.auth(), "pt-PT"));

        assertThat(idOf(turnOn(bea, address, phone.p256dh(), phone.auth(), "pt-PT")))
                .isEqualTo(id);

        assertThat(devices.of(ana)).isEmpty();
        assertThat(devices.of(bea)).extracting(Device::id).containsExactly(id);
        assertProblem(turnOff(ana, id), HttpStatus.NOT_FOUND, "notification_device_not_found");
        assertThat(devices.of(bea)).hasSize(1);
    }

    @Test
    void turnsThemOffForThatDeviceOnly() {
        UUID id = idOf(turnOn(ana, address, phone.p256dh(), phone.auth(), "pt-PT"));
        UUID laptop = idOf(turnOn(ana, address + "-laptop", phone.p256dh(), phone.auth(), "pt-PT"));

        assertThat(turnOff(ana, id)).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(devices.of(ana)).extracting(Device::id).containsExactly(laptop);
        assertProblem(turnOff(ana, id), HttpStatus.NOT_FOUND, "notification_device_not_found");
    }

    /** Every form of address that is not a push service's is in {@link PushServiceTests}. */
    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/abc", "http://web.push.apple.com/abc", "not an address", "https://["})
    void refusesAnAddressThatIsNotAPushServices(String other) {
        MvcTestResult answer = turnOn(ana, other, phone.p256dh(), phone.auth(), "pt-PT");

        assertProblem(answer, HttpStatus.UNPROCESSABLE_CONTENT, "push_service_not_supported");
        assertThat(devices.of(ana)).isEmpty();
    }

    @Test
    void refusesKeysNoMessageCanBeEncryptedWith() {
        // The right length, but the point is not on the curve: only the server can tell.
        byte[] point = Base64.getUrlDecoder().decode(phone.p256dh());
        point[64] ^= 1;
        String notAPoint = Base64.getUrlEncoder().withoutPadding().encodeToString(point);

        assertProblem(turnOn(ana, address, notAPoint, phone.auth(), "en"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(turnOn(ana, address, "short", phone.auth(), "en"), HttpStatus.BAD_REQUEST, "bad_request");
        assertProblem(turnOn(ana, address, phone.p256dh(), "short", "en"), HttpStatus.BAD_REQUEST, "bad_request");
        assertThat(devices.of(ana)).isEmpty();
    }

    @Test
    void refusesALanguageTheAppDoesNotHave() {
        assertProblem(turnOn(ana, address, phone.p256dh(), phone.auth(), "fr"), HttpStatus.BAD_REQUEST, "bad_request");
    }

    @Test
    void needsASession() {
        assertThat(mvc.get().uri("/v1/notifications/key")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.post()
                        .uri(DEVICES)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(device(address, phone.p256dh(), phone.auth(), "en")))
                .hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.delete().uri(DEVICES + "/" + UUID.randomUUID()).with(csrf()))
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** As here, where {@code moneytrail.push.enabled} is off: a developer's machine sends nothing. */
    @Test
    void whereSendingIsOffANotificationIsOnlyALineInTheLogWithoutWhatItSays(CapturedOutput output) {
        turnOn(ana, address, phone.p256dh(), phone.auth(), "en");

        transactions.executeWithoutResult(status -> notifications.send(
                ana,
                new Notification(
                        "a-topic",
                        "/budgets",
                        new Notification.Text("An English title", "An English body"),
                        new Notification.Text("Um título", "Um texto"))));

        await().atMost(Duration.ofSeconds(10))
                .until(() -> output.getAll().contains("Sent a notification, to this log only"));
        assertThat(output.getAll())
                .doesNotContain(address, phone.p256dh(), phone.auth(), "An English title", "An English body");
    }

    private MvcTestResult turnOn(UUID userId, String endpoint, String p256dh, String auth, String language) {
        return mvc.post()
                .uri(DEVICES)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(device(endpoint, p256dh, auth, language))
                .exchange();
    }

    private MvcTestResult turnOff(UUID userId, UUID id) {
        return mvc.delete()
                .uri(DEVICES + "/" + id)
                .with(user(userId.toString()))
                .with(csrf())
                .exchange();
    }

    /** What the browser's {@code PushSubscription.toJSON()} gives, and the app's language. */
    private static String device(String endpoint, String p256dh, String auth, String language) {
        return """
                {"endpoint": "%s", "keys": {"p256dh": "%s", "auth": "%s"}, "language": "%s"}""".formatted(endpoint, p256dh, auth, language);
    }

    private static void assertProblem(MvcTestResult answer, HttpStatus status, String code) {
        assertThat(answer).hasStatus(status).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(read(answer, "$.code")).isEqualTo(code);
    }

    private static UUID idOf(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return UUID.fromString(read(answer, "$.id"));
    }

    private static String read(MvcTestResult answer, String path) {
        return JsonPath.read(bodyOf(answer), path);
    }

    private static String bodyOf(MvcTestResult answer) {
        return new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "notifications-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }
}
