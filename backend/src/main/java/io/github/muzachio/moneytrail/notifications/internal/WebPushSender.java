package io.github.muzachio.moneytrail.notifications.internal;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a message to the push service of the device's browser (Web Push, RFC 8030), encrypted for the
 * device and signed by the app.
 *
 * <p>It uses Java's own HTTP client, not Spring's: Spring's records each request as a span, with the
 * whole address as an attribute, and the address identifies the device.
 */
final class WebPushSender implements PushSender, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(WebPushSender.class);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(10);

    /** 24 bytes are the 32 base64url characters a topic may have (RFC 8030, section 5.4). */
    private static final int TOPIC_BYTES = 24;

    private final ApplicationTokens tokens;
    private final JsonMapper json;
    // Redirects are not followed: the address was checked (PushService), where it leads to was not.
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    WebPushSender(ApplicationTokens tokens, JsonMapper json) {
        this.tokens = tokens;
        this.json = json;
    }

    @Override
    public Outcome send(Device device, PushMessage message, Duration timeToLive) {
        HttpRequest request = HttpRequest.newBuilder(device.endpoint())
                .timeout(ANSWER_TIMEOUT)
                .header("Authorization", tokens.authorization(device.endpoint()))
                .header("Content-Type", "application/octet-stream")
                .header("Content-Encoding", "aes128gcm")
                // Apple's service refuses a time to live of 0.
                .header("TTL", String.valueOf(Math.max(1, timeToLive.toSeconds())))
                .header("Topic", topic(message.tag()))
                .POST(BodyPublishers.ofByteArray(
                        MessageEncryption.encrypt(json.writeValueAsBytes(message), device.keys())))
                .build();
        String maker = PushService.makerOf(device.endpoint());
        int status = statusOf(request, maker);
        if (status / 100 == 2) {
            log.info("Sent a notification through the push service of {}", maker);
            return Outcome.ACCEPTED;
        }
        if (status == 404 || status == 410) {
            return Outcome.DEVICE_GONE;
        }
        throw new PushFailedException("The push service of " + maker + " answered " + status);
    }

    @Override
    public void close() {
        http.close();
    }

    private int statusOf(HttpRequest request, String maker) {
        try {
            return http.send(request, BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            throw new PushFailedException("The push service of " + maker + " did not answer ("
                    + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PushFailedException("Interrupted while the push service of " + maker + " answered");
        }
    }

    /**
     * A message still waiting for a device that is off is replaced by a later one with its topic. The
     * push service can read it, unlike the message, so it gets a hash.
     */
    private static String topic(String tag) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(tag.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().encodeToString(Arrays.copyOf(hash, TOPIC_BYTES));
        } catch (GeneralSecurityException e) {
            throw P256.missingAlgorithm(e);
        }
    }
}
