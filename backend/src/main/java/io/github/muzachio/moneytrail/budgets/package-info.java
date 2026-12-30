/**
 * Monthly limits for a person's expense categories, and the alerts when the spending of the month in
 * progress reaches 80% and 100% of one (ADR-0020, ADR-0022). What was spent is the reports' figure,
 * never a total of its own, and {@code notifications} sends the alerts.
 */
@ApplicationModule(displayName = "Budgets")
@NullMarked
package io.github.muzachio.moneytrail.budgets;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
