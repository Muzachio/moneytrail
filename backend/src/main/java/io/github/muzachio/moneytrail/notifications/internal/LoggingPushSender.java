package io.github.muzachio.moneytrail.notifications.internal;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Takes the place of {@link WebPushSender} locally and in tests, where nothing must reach a real
 * device. It says that a notification was sent, never to whom or what it says.
 */
final class LoggingPushSender implements PushSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingPushSender.class);

    @Override
    public Outcome send(Device device, PushMessage message, Duration timeToLive) {
        log.info("Sent a notification, to this log only: moneytrail.push.enabled is off");
        return Outcome.ACCEPTED;
    }
}
