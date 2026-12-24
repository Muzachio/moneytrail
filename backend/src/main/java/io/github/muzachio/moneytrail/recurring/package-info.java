/**
 * Recurring rules: an expense, an income or a transfer repeated every week, month or year, and the
 * daily job that records each occurrence on its day through {@code personal} (ADR-0018).
 */
@ApplicationModule(displayName = "Recurring transactions")
@NullMarked
package io.github.muzachio.moneytrail.recurring;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
