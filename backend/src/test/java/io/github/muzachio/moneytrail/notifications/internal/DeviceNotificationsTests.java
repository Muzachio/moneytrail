package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import io.github.muzachio.moneytrail.CollectedSpans;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.notifications.Notification;
import io.github.muzachio.moneytrail.notifications.Notifications;
import io.github.muzachio.moneytrail.shared.api.model.Language;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A notification on its way from {@link Notifications#send} to the devices, through the outbox and the
 * real sender (ADR-0022), with a push service on this machine. The request itself is checked in
 * {@link WebPushSenderTests}, and the hourly resubmission of what failed in shared.events.
 */
@AutoConfigureMockMvc
@AutoConfigureTracing
@Import(CollectedSpans.class)
@TestPropertySource(properties = {"moneytrail.push.enabled=true", "moneytrail.push.keys=" + RfcExample.SENDER_PAIR})
@ExtendWith(OutputCaptureExtension.class)
class DeviceNotificationsTests extends PostgresIntegrationTest {

    private static final Notification ALERT = new Notification(
            "budget/0197f0a0-0000-7000-8000-000000000001/2026-12/80",
            "/budgets",
            new Notification.Text("Food: 80% spent", "The December budget is almost used up."),
            new Notification.Text("Alimentação: 80% gasto", "O orçamento de dezembro está quase no fim."));

    @Autowired
    private Notifications notifications;

    @Autowired
    private DeviceStore devices;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Autowired
    private CollectedSpans spans;

    private final PushServiceDouble pushService = new PushServiceDouble();
    private final TestDevice phone = new TestDevice();
    private final TestDevice laptop = new TestDevice();
    private UUID ana;
    private UUID bea;

    @BeforeEach
    void twoPeopleAndAnEmptyOutbox() {
        jdbc.sql("DELETE FROM event_publication").update();
        ana = newUser("Ana");
        bea = newUser("Bea");
    }

    @AfterEach
    void stopThePushService() {
        pushService.close();
    }

    @Test
    void reachesEveryDeviceOfThePersonInItsLanguageAndNobodyElses() throws GeneralSecurityException {
        turnOn(ana, "phone", phone, Language.PT_PT);
        turnOn(ana, "laptop", laptop, Language.EN);
        turnOn(bea, "beas-phone", new TestDevice(), Language.EN);

        send(ana, ALERT);
        awaitAnEmptyOutbox();

        String onThePhone = messageFor("phone", phone);
        assertThat(JsonPath.<String>read(onThePhone, "$.title")).isEqualTo("Alimentação: 80% gasto");
        assertThat(JsonPath.<String>read(onThePhone, "$.body")).isEqualTo("O orçamento de dezembro está quase no fim.");
        assertThat(JsonPath.<String>read(onThePhone, "$.language")).isEqualTo("pt-PT");
        String onTheLaptop = messageFor("laptop", laptop);
        assertThat(JsonPath.<String>read(onTheLaptop, "$.title")).isEqualTo("Food: 80% spent");
        assertThat(JsonPath.<String>read(onTheLaptop, "$.language")).isEqualTo("en");
        assertThat(JsonPath.<String>read(onTheLaptop, "$.tag")).isEqualTo(ALERT.topic());
        assertThat(JsonPath.<String>read(onTheLaptop, "$.path")).isEqualTo("/budgets");
        assertThat(pushService.received()).hasSize(2);
    }

    /** It is sent because of what the caller's transaction wrote, so it shares its fate. */
    @Test
    void leavesOnlyIfTheTransactionThatAskedForItCommits() {
        turnOn(ana, "phone", phone, Language.PT_PT);

        transactions.executeWithoutResult(status -> {
            notifications.send(ana, ALERT);
            status.setRollbackOnly();
        });

        assertThat(publicationsLeft()).isZero();
        assertThat(pushService.received()).isEmpty();
        assertThatThrownBy(() -> notifications.send(ana, ALERT)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void onlyTheDeviceThatFailedIsTriedAgain() throws GeneralSecurityException {
        turnOn(ana, "phone", phone, Language.PT_PT);
        turnOn(ana, "laptop", laptop, Language.EN);
        pushService.answer("phone", 503);

        send(ana, ALERT);
        awaitOneFailedPublication();
        assertThat(pushService.receivedFor("laptop")).hasSize(1);

        pushService.answer("phone", 201);
        resubmit();
        awaitAnEmptyOutbox();

        assertThat(pushService.receivedFor("phone")).hasSize(2);
        assertThat(pushService.receivedFor("laptop")).as("not a second time").hasSize(1);
        assertThat(JsonPath.<String>read(messageFor("phone", phone), "$.title")).isEqualTo("Alimentação: 80% gasto");
    }

    /** The push service keeps it for a device that is off, for a day from when it was asked for. */
    @Test
    void waitsADayAtMostForADeviceThatIsOff() {
        turnOn(ana, "phone", phone, Language.PT_PT);

        send(ana, ALERT);
        awaitAnEmptyOutbox();

        assertThat(Integer.parseInt(pushService.received().getFirst().header("TTL")))
                .isBetween(86_400 - 60, 86_400);
    }

    @Test
    void oneThatCouldNotBeSentForADayIsGivenUp() {
        UUID device = turnOn(ana, "phone", phone, Language.PT_PT);
        Instant yesterday = Instant.now().minus(DeviceNotificationListener.LIFETIME);

        transactions.executeWithoutResult(status -> events.publishEvent(
                new DeviceNotification(device, ana, ALERT.topic(), "/budgets", "Title", "Body", yesterday)));
        awaitAnEmptyOutbox();

        assertThat(pushService.received()).isEmpty();
        assertThat(devices.of(ana)).as("the device itself stays").hasSize(1);
    }

    @Test
    void aDeviceThatIsGoneIsDeletedAndNotTriedAgain() {
        turnOn(ana, "phone", phone, Language.PT_PT);
        UUID stillThere = turnOn(ana, "laptop", laptop, Language.EN);
        pushService.answer("phone", 410);

        send(ana, ALERT);
        awaitAnEmptyOutbox();

        assertThat(devices.of(ana)).extracting(Device::id).containsExactly(stillThere);
        assertThat(pushService.receivedFor("phone")).hasSize(1);
    }

    /** Between the failure and the next try, someone else signed in on the device. */
    @Test
    void aDeviceThatChangedHandsDoesNotGetTheLastPersonsNotification() {
        UUID device = turnOn(ana, "phone", phone, Language.PT_PT);
        pushService.answer("phone", 503);
        send(ana, ALERT);
        awaitOneFailedPublication();

        assertThat(turnOn(bea, "phone", phone, Language.PT_PT)).isEqualTo(device);
        pushService.answer("phone", 201);
        resubmit();
        awaitAnEmptyOutbox();

        assertThat(pushService.received()).as("only the one that failed").hasSize(1);
        assertThat(devices.of(bea)).hasSize(1);
    }

    /** The pool is small, so a push service that is slow to answer must not keep the app waiting too. */
    @Test
    void holdsNoDatabaseConnectionWhileThePushServiceAnswers() throws SQLException {
        turnOn(ana, "phone", phone, Language.PT_PT);
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        AtomicBoolean allFree = new AtomicBoolean();
        // Others use one for a moment (this test, asking and waiting); one held here never comes back.
        pushService.beforeAnswering(() -> {
            await().atMost(Duration.ofSeconds(5)).until(() -> pool.getActiveConnections() == 0);
            allFree.set(true);
        });

        send(ana, ALERT);
        awaitAnEmptyOutbox();

        assertThat(allFree).isTrue();
    }

    /**
     * What identifies a device or tells what a person was notified of: its address, its keys, and the
     * text. Here on every way in and out: turning notifications on, accepted and refused, and a send
     * that works, fails, finds nobody or finds the device gone.
     */
    @Test
    void noLogLineTraceOrResponseHasADevicesAddressItsKeysOrTheText(CapturedOutput output) {
        String address = "https://web.push.apple.com/registered-" + UUID.randomUUID();
        String elsewhere = "https://example.com/elsewhere-" + UUID.randomUUID();
        TestDevice tablet = new TestDevice();
        List<MvcTestResult> answers = new ArrayList<>();
        answers.add(register(200, json(address, tablet.p256dh(), tablet.auth(), "en")));
        answers.add(register(422, json(elsewhere, tablet.p256dh(), tablet.auth(), "en")));
        answers.add(register(400, json(address, tablet.p256dh() + "x", tablet.auth(), "en")));
        answers.add(register(400, json(address, tablet.p256dh(), tablet.auth() + "x", "en")));
        answers.add(register(400, json(address, tablet.p256dh(), tablet.auth(), "fr")));
        answers.add(register(400, json(address + "x".repeat(2048), tablet.p256dh(), tablet.auth(), "en")));
        answers.add(register(400, json(address, tablet.p256dh(), tablet.auth(), "en") + "}{"));
        answers.add(register(
                400, json(address, tablet.p256dh(), tablet.auth(), "en").replace("}", "")));

        // Only to this machine's push service: the device registered above is on Apple's.
        TestDevice unreachable = new TestDevice();
        turnOn(bea, "taken", phone, Language.PT_PT);
        turnOn(bea, "refused", laptop, Language.EN);
        turnOn(bea, "gone", new TestDevice(), Language.EN);
        devices.save(bea, URI.create("http://127.0.0.1:9/send/unreachable"), unreachable.keys(), Language.EN);
        pushService.answer("refused", 403);
        pushService.answer("gone", 410);
        send(bea, ALERT);
        await().atMost(Duration.ofSeconds(20))
                .until(() -> pushService.received().size() == 3
                        && publicationStatuses().equals(List.of("FAILED", "FAILED")));
        tracerProvider.forceFlush();

        List<String> secrets = Stream.of(phone, laptop, tablet, unreachable)
                .flatMap(device -> Stream.of(device.p256dh(), device.auth()))
                .collect(Collectors.toCollection(ArrayList::new));
        secrets.addAll(List.of("/registered-", "/elsewhere-", "/send/", RfcExample.SENDER_PRIVATE_KEY));
        for (Notification.Text text : List.of(ALERT.english(), ALERT.portuguese())) {
            secrets.addAll(List.of(text.title(), text.body()));
        }
        String[] none = secrets.toArray(String[]::new);

        assertThat(output.getAll())
                .as("log lines")
                .contains("Sent a notification through the push service of an unknown maker")
                .contains("The push service of an unknown maker answered 403")
                .contains("The push service of an unknown maker did not answer")
                .doesNotContain(none);
        assertThat(spans.ended())
                .as("the requests were traced")
                .anySatisfy(span -> assertThat(span.getName()).contains("/v1/notifications/devices"));
        assertThat(spans.ended())
                .as("trace attributes and events")
                .allSatisfy(span -> assertThat(CollectedSpans.describe(span)).doesNotContain(none));
        assertThat(answers)
                .as("responses")
                .allSatisfy(answer -> assertThat(bodyOf(answer)).doesNotContain(none));
    }

    private void send(UUID userId, Notification notification) {
        transactions.executeWithoutResult(status -> notifications.send(userId, notification));
    }

    /** As the hourly job does (shared.events), without the wait it gives a listener still running. */
    private void resubmit() {
        failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO));
    }

    /** Straight into the table: the API takes no address on this machine. */
    private UUID turnOn(UUID userId, String name, TestDevice device, Language language) {
        return devices.save(userId, pushService.addressOf(name), device.keys(), language);
    }

    private String messageFor(String name, TestDevice device) throws GeneralSecurityException {
        byte[] body = pushService.receivedFor(name).getLast().body();
        return new String(device.decrypt(body), StandardCharsets.UTF_8);
    }

    private void awaitAnEmptyOutbox() {
        await().atMost(Duration.ofSeconds(10)).until(() -> publicationsLeft() == 0);
    }

    private void awaitOneFailedPublication() {
        await().atMost(Duration.ofSeconds(10)).until(() -> publicationStatuses().equals(List.of("FAILED")));
    }

    private int publicationsLeft() {
        return publicationStatuses().size();
    }

    private List<String> publicationStatuses() {
        return jdbc.sql("SELECT status FROM event_publication")
                .query((row, rowNumber) -> String.valueOf(row.getString("status")))
                .list();
    }

    private MvcTestResult register(int status, String body) {
        MvcTestResult answer = mvc.post()
                .uri("/v1/notifications/devices")
                .with(user(ana.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
        assertThat(answer).hasStatus(status);
        return answer;
    }

    private static String json(String endpoint, String p256dh, String auth, String language) {
        return """
                {"endpoint": "%s", "keys": {"p256dh": "%s", "auth": "%s"}, "language": "%s"}""".formatted(endpoint, p256dh, auth, language);
    }

    private static String bodyOf(MvcTestResult answer) {
        return new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private UUID newUser(String name) {
        return jdbc.sql("INSERT INTO users (email, name) VALUES (:email, :name) RETURNING id")
                .param("email", "device-notifications-" + UUID.randomUUID() + "@example.com")
                .param("name", name)
                .query(UUID.class)
                .single();
    }
}
