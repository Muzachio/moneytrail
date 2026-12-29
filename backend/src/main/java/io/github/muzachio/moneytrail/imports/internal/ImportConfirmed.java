package io.github.muzachio.moneytrail.imports.internal;

import java.util.UUID;

/**
 * The person confirmed an import, published in the transaction that stored their choices. It holds an
 * id only: the outbox writes it to {@code event_publication}, where nothing of a statement belongs.
 */
record ImportConfirmed(UUID importId) {}
