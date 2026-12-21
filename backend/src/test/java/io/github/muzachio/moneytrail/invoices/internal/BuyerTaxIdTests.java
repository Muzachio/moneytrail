package io.github.muzachio.moneytrail.invoices.internal;

import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.BUYER;
import static io.github.muzachio.moneytrail.invoices.internal.ReceiptCodes.invoice;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import io.github.muzachio.moneytrail.PostgresIntegrationTest;
import io.github.muzachio.moneytrail.identity.UserSignedIn;
import io.github.muzachio.moneytrail.ledger.Account;
import io.github.muzachio.moneytrail.ledger.LedgerOwner;
import io.github.muzachio.moneytrail.ledger.LedgerService;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The buyer's tax ID (field B) never leaves the parser (ADR-0019). The app removes it before
 * sending, but a client that does not must not get it kept either: every request here carries it,
 * the ones that succeed and the ones refused at each step, and afterwards no table, log line, trace
 * attribute or response holds it. The tax ID is an invented one ({@link ReceiptCodes#BUYER}).
 */
@AutoConfigureMockMvc
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class BuyerTaxIdTests extends PostgresIntegrationTest {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Autowired
    private CollectedSpans spans;

    @Test
    void theBuyersTaxIdIsInNoTableLogLineTraceOrResponse(CapturedOutput output) {
        UUID ana = signedInUser();
        UUID checking = createAccount(ana);
        UUID food = categoryOf(ana, "food");
        String code = invoice("FT A/1");
        assertThat(code).as("the requests carry the buyer's tax ID").contains("*B:" + BUYER + "*");
        List<MvcTestResult> answers = new ArrayList<>();

        answers.add(expect(HttpStatus.OK, parse(ana, json(code))));
        MvcTestResult created = expect(HttpStatus.CREATED, create(ana, body(code, checking, food)));
        answers.add(created);
        answers.add(expect(HttpStatus.OK, get(ana, "/v1/invoices/" + read(created, "$.id"))));
        answers.add(expect(HttpStatus.OK, get(ana, "/v1/transactions/" + read(created, "$.transactionId"))));
        // Refused by the parser, as recorded already, by personal, and by the request's schema.
        answers.add(expect(HttpStatus.UNPROCESSABLE_CONTENT, parse(ana, json(code.replace("*E:N*", "*E:A*")))));
        answers.add(expect(HttpStatus.CONFLICT, create(ana, body(code, checking, food))));
        answers.add(expect(
                HttpStatus.UNPROCESSABLE_CONTENT, create(ana, body(invoice("FT A/2"), checking, UUID.randomUUID()))));
        answers.add(expect(HttpStatus.BAD_REQUEST, parse(ana, json(code + "*Z:" + "x".repeat(2000)))));
        answers.add(expect(HttpStatus.BAD_REQUEST, create(ana, """
                {"qrCode": "%s", "accountId": "not an id", "categoryId": "%s", "description": "Corner shop"}""".formatted(code, food))));
        answers.add(expect(HttpStatus.BAD_REQUEST, parse(ana, "{\"qrCode\": \"" + code + "\"")));
        tracerProvider.forceFlush();

        assertThat(answers)
                .as("responses")
                .allSatisfy(answer -> assertThat(bodyOf(answer)).doesNotContain(BUYER));
        assertThat(output.getAll()).as("log lines").doesNotContain(BUYER);
        assertThat(spans.ended())
                .as("the requests were traced")
                .anySatisfy(span -> assertThat(span.getName()).contains("post"));
        assertThat(spans.ended())
                .as("trace attributes and events")
                .allSatisfy(span -> assertThat(describe(span)).doesNotContain(BUYER));
        assertThat(jdbc.sql("SELECT count(*) FROM receipts WHERE user_id = :userId")
                        .param("userId", ana)
                        .query(Long.class)
                        .single())
                .as("the receipt was stored")
                .isOne();
        assertThat(tablesHolding(BUYER)).as("tables").isEmpty();
    }

    /**
     * Every table of the schema, read whole: each row as text, which covers the text, json and
     * numeric columns, and each {@code bytea} column searched for the tax ID's bytes, since its text
     * form is hexadecimal.
     */
    private List<String> tablesHolding(String text) {
        List<String> tables = jdbc.sql("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
                        ORDER BY table_name""")
                .query((row, rowNumber) -> row.getString("table_name"))
                .list();
        assertThat(tables).contains("receipts", "merchants", "idempotency_keys", "event_publication");
        List<String> holding = new ArrayList<>();
        for (String table : tables) {
            long rows = jdbc.sql("SELECT count(*) FROM \"%s\" t WHERE t::text LIKE :pattern".formatted(table))
                    .param("pattern", "%" + text + "%")
                    .query(Long.class)
                    .single();
            if (rows > 0) {
                holding.add(table);
            }
        }
        List<String[]> binaryColumns = jdbc.sql("""
                        SELECT table_name, column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND data_type = 'bytea'""")
                .query((row, rowNumber) -> new String[] {row.getString("table_name"), row.getString("column_name")})
                .list();
        for (String[] column : binaryColumns) {
            long rows = jdbc.sql("SELECT count(*) FROM \"%s\" WHERE position(convert_to(:text, 'UTF8') IN \"%s\") > 0"
                            .formatted(column[0], column[1]))
                    .param("text", text)
                    .query(Long.class)
                    .single();
            if (rows > 0) {
                holding.add(column[0] + "." + column[1]);
            }
        }
        return holding;
    }

    private static String describe(SpanData span) {
        return span.getName() + " " + span.getAttributes() + " " + span.getEvents() + " " + span.getStatus();
    }

    private static MvcTestResult expect(HttpStatus status, MvcTestResult result) {
        assertThat(result).hasStatus(status);
        return result;
    }

    private static String json(String code) {
        return "{\"qrCode\": \"" + code + "\"}";
    }

    private static String body(String code, UUID accountId, UUID categoryId) {
        return """
                {"qrCode": "%s", "accountId": "%s", "categoryId": "%s", "description": "Corner shop"}""".formatted(code, accountId, categoryId);
    }

    private UUID signedInUser() {
        UUID userId = jdbc.sql("INSERT INTO users (email, name) VALUES (:email, 'Buyer Tax ID Test') RETURNING id")
                .param("email", "buyer-tax-id-" + UUID.randomUUID() + "@example.com")
                .query(UUID.class)
                .single();
        transactions.executeWithoutResult(status -> events.publishEvent(new UserSignedIn(userId)));
        return userId;
    }

    private UUID createAccount(UUID userId) {
        MvcTestResult created = post(userId, "/v1/accounts", """
                {"name": "Everyday checking", "type": "CHECKING", "currency": "EUR"}""");
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(read(created, "$.id"));
    }

    private UUID categoryOf(UUID userId, String key) {
        UUID ledgerId =
                ledger.findLedger(LedgerOwner.user(userId)).orElseThrow().id();
        return ledger.accounts(ledgerId).stream()
                .filter(account -> key.equals(account.subtype()))
                .map(Account::id)
                .findFirst()
                .orElseThrow();
    }

    private MvcTestResult parse(UUID userId, String body) {
        return post(userId, "/v1/invoices/parse", body);
    }

    private MvcTestResult create(UUID userId, String body) {
        return post(userId, "/v1/invoices", body);
    }

    private MvcTestResult get(UUID userId, String uri) {
        return mvc.get().uri(uri).with(user(userId.toString())).exchange();
    }

    private MvcTestResult post(UUID userId, String uri, String body) {
        return mvc.post()
                .uri(uri)
                .with(user(userId.toString()))
                .with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private static String read(MvcTestResult result, String path) {
        return JsonPath.read(bodyOf(result), path);
    }

    private static String bodyOf(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** Keeps every span the app ends, as the exporter would receive it. */
    static final class CollectedSpans implements SpanProcessor {

        private final List<SpanData> ended = new CopyOnWriteArrayList<>();

        List<SpanData> ended() {
            return List.copyOf(ended);
        }

        @Override
        public void onStart(Context parentContext, ReadWriteSpan span) {}

        @Override
        public boolean isStartRequired() {
            return false;
        }

        @Override
        public void onEnd(ReadableSpan span) {
            ended.add(span.toSpanData());
        }

        @Override
        public boolean isEndRequired() {
            return true;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SpanCollection {

        @Bean
        CollectedSpans collectedSpans() {
            return new CollectedSpans();
        }
    }
}
