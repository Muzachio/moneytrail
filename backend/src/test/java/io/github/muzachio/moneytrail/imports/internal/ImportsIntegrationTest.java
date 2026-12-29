package io.github.muzachio.moneytrail.imports.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** A user with two accounts and the requests of /v1/imports. Every statement is invented. */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
abstract class ImportsIntegrationTest extends PostgresIntegrationTest {

    static final String SIGNED = """
            {"dateColumn": 0, "descriptionColumn": 1, "amountColumn": 2, "moneyOut": "MINUS"}""";

    @Autowired
    protected MockMvcTester mvc;

    @Autowired
    protected ApplicationEventPublisher events;

    @Autowired
    protected TransactionTemplate transactions;

    @Autowired
    protected JdbcClient jdbc;

    UUID ana;
    UUID checking;
    UUID savings;
    UUID food;
    UUID salary;

    @BeforeEach
    void signInAnaWithTwoAccounts() {
        ana = signedInUser();
        checking = createAccount(ana, "Everyday checking");
        savings = createAccount(ana, "Emergency fund");
        food = categoryOf(ana, "food");
        salary = categoryOf(ana, "salary");
    }

    /** Uploads the file and maps it as date, description and a signed amount. */
    MvcTestResult review(UUID accountId, String file) {
        MvcTestResult reviewed = map(ana, idOf(upload(ana, accountId, file)), SIGNED);
        assertThat(reviewed).hasStatusOk();
        return reviewed;
    }

    void archiveCategory(UUID categoryId) {
        assertThat(patchJson(ana, "/v1/categories/" + categoryId, """
                {"archived": true}""")).hasStatusOk();
    }

    UUID record(String transaction) {
        return idOf(postJson(ana, "/v1/transactions", transaction));
    }

    String expense(UUID accountId, long minor, String description, String day) {
        return """
                {"type": "EXPENSE", "amount": {"amountMinor": %d, "currency": "EUR"}, "occurredOn": "%s",
                 "description": "%s", "categoryId": "%s", "accountId": "%s"}""".formatted(minor, day, description, food, accountId);
    }

    /** Beside the two opening balances. */
    long entriesOf(UUID userId) {
        return jdbc.sql("SELECT count(*) - 2 FROM journal_entries WHERE created_by = :user")
                .param("user", userId)
                .query(Long.class)
                .single();
    }

    MvcTestResult upload(UUID userId, UUID accountId, String file) {
        return upload(userId, accountId, file.getBytes(StandardCharsets.UTF_8));
    }

    MvcTestResult upload(UUID userId, UUID accountId, byte[] file) {
        return mvc.post()
                .uri("/v1/imports?accountId=" + accountId)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType("text/csv")
                .content(file)
                .exchange();
    }

    MvcTestResult map(UUID userId, UUID importId, String mapping) {
        return putJson(userId, "/v1/imports/" + importId + "/mapping", mapping);
    }

    MvcTestResult get(UUID userId, UUID importId) {
        return mvc.get()
                .uri("/v1/imports/" + importId)
                .with(user(userId.toString()))
                .exchange();
    }

    MvcTestResult discard(UUID userId, UUID importId) {
        return mvc.delete()
                .uri("/v1/imports/" + importId)
                .with(user(userId.toString()))
                .with(csrf())
                .exchange();
    }

    MvcTestResult postJson(UUID userId, String uri, String body) {
        return mvc.post()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    MvcTestResult putJson(UUID userId, String uri, String body) {
        return mvc.put()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    MvcTestResult patchJson(UUID userId, String uri, String body) {
        return mvc.patch()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    UUID createAccount(UUID userId, String name) {
        return idOf(postJson(userId, "/v1/accounts", """
                {"name": "%s", "type": "CHECKING", "currency": "EUR",
                 "openingBalance": {"amountMinor": 100000, "currency": "EUR"}}""".formatted(name)));
    }

    UUID categoryOf(UUID userId, String key) {
        String categories = textOf(
                mvc.get().uri("/v1/categories").with(user(userId.toString())).exchange());
        List<String> found = JsonPath.read(categories, "$.items[?(@.key == '" + key + "')].id");
        return UUID.fromString(found.getFirst());
    }

    UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Imports Test') RETURNING id")
                .param("email", "imports-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    static UUID idOf(MvcTestResult result) {
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(JsonPath.read(textOf(result), "$.id"));
    }

    static String textOf(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result)
                .hasStatus(status)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo(code);
    }
}
