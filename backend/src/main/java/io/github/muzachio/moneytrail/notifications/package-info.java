/**
 * Notifications on people's phones and computers (ADR-0022): the devices each person turned them on
 * for, and sending to them over Web Push, through the outbox.
 */
@ApplicationModule(displayName = "Notifications")
@NullMarked
package io.github.muzachio.moneytrail.notifications;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
