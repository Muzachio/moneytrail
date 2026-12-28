package io.github.muzachio.moneytrail.notifications.internal;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells a push service that a message comes from this app (VAPID, RFC 8292): a token for that service,
 * signed with the app's private key. A token is used again until shortly before it ends, since Apple
 * asks for a new one no more than once an hour.
 */
final class ApplicationTokens {

    /** The RFC allows a day at most, counted by the push service's clock; half leaves room for both. */
    static final Duration LIFETIME = Duration.ofHours(12);

    /** So that no message leaves with a token about to end. */
    static final Duration RENEWED_BEFORE_THE_END = Duration.ofHours(1);

    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final String HEADER = encode("""
            {"typ":"JWT","alg":"ES256"}""".getBytes(StandardCharsets.US_ASCII));

    private final ApplicationKeys keys;
    private final String contact;
    private final JsonMapper json;
    private final InstantSource clock;
    private final ConcurrentMap<String, Token> tokens = new ConcurrentHashMap<>();

    /**
     * Tokens signed with the app's keys.
     *
     * @param contact a URL where a push service can find who runs the app, required by Apple's
     */
    ApplicationTokens(ApplicationKeys keys, String contact, JsonMapper json, InstantSource clock) {
        this.keys = keys;
        this.contact = contact;
        this.json = json;
        this.clock = clock;
    }

    /** The {@code Authorization} header of a request to this address. */
    String authorization(URI endpoint) {
        Instant now = clock.instant();
        Token token = tokens.compute(
                originOf(endpoint),
                (origin, current) ->
                        current != null && now.isBefore(current.renewedAt()) ? current : sign(origin, now));
        return "vapid t=" + token.text() + ", k=" + keys.publicKeyText();
    }

    private Token sign(String origin, Instant now) {
        Instant end = now.plus(LIFETIME);
        String claims =
                encode(json.writeValueAsBytes(Map.of("aud", origin, "exp", end.getEpochSecond(), "sub", contact)));
        String content = HEADER + "." + claims;
        String signature = encode(keys.sign(content.getBytes(StandardCharsets.US_ASCII)));
        return new Token(content + "." + signature, end.minus(RENEWED_BEFORE_THE_END));
    }

    /** The push service, without the part of the address that names the device. */
    private static String originOf(URI endpoint) {
        return endpoint.getScheme() + "://" + endpoint.getAuthority();
    }

    private static String encode(byte[] bytes) {
        return BASE64.encodeToString(bytes);
    }

    private record Token(String text, Instant renewedAt) {}
}
