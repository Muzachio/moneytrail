package io.github.muzachio.moneytrail.notifications.internal;

import io.github.muzachio.moneytrail.shared.api.model.Language;
import java.net.URI;
import java.util.UUID;

/**
 * A browser on a phone or computer where a person turned notifications on.
 *
 * @param endpoint where the browser's push service takes messages for it. It identifies the device, so
 *     it never goes into a log line, a trace or an exception's message
 */
record Device(UUID id, URI endpoint, DeviceKeys keys, Language language) {}
