/**
 * Receipts read from the fiscal QR code of Portuguese invoices, and each person's memory of the
 * merchants they buy from (ADR-0019).
 */
@ApplicationModule(displayName = "Invoices")
@NullMarked
package io.github.muzachio.moneytrail.invoices;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
