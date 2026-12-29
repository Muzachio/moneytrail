package io.github.muzachio.moneytrail.notifications.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Sending notifications (ADR-0022).
 *
 * @param enabled whether they really leave the app. Off by default, so neither a developer's machine
 *     nor a test ever sends one; production turns it on (application-prod.yml)
 * @param keys the app's key pair, a secret ({@link ApplicationKeys#parse}); only read when enabled
 * @param contact a URL where a push service can find who runs the app
 */
@ConfigurationProperties("moneytrail.push")
record PushProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String keys,
        String contact) {}
