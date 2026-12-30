/**
 * Read-side queries for the dashboard: the sums of a user's income and spending by category and by
 * month. It reads the ledger's tables with SQL and never writes them (ADR-0011). A group's spending
 * (#133) also reads the {@code groups} module's expense tables, which only that module writes
 * (ADR-0017). {@code budgets} asks it for a month's spending (#144).
 */
@ApplicationModule(displayName = "Reports")
@NullMarked
package io.github.muzachio.moneytrail.reports;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
