package io.github.muzachio.moneytrail.notifications.internal;

import java.time.Duration;

/** Sends a message to one device. */
interface PushSender {

    enum Outcome {
        /** The push service took the message. Whether the device showed it, nobody tells the app. */
        ACCEPTED,
        /** The browser gave up its subscription, or the app was removed: nothing sent there will arrive. */
        DEVICE_GONE
    }

    /**
     * Hands the message to the push service of the device's browser.
     *
     * @param timeToLive how long the push service keeps the message for a device that is off
     * @throws PushFailedException if the message was not taken and may be sent again
     */
    Outcome send(Device device, PushMessage message, Duration timeToLive);
}
