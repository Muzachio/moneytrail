package io.github.muzachio.moneytrail.recurring.internal;

/** How often a rule repeats, counted from its first day (api/openapi.yaml, RecurringFrequency). */
enum Frequency {
    WEEKLY,
    MONTHLY,
    YEARLY
}
