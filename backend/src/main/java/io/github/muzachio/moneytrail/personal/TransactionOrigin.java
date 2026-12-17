package io.github.muzachio.moneytrail.personal;

import java.util.UUID;

/**
 * What another module recorded a personal transaction from (ADR-0018). {@code personal} keeps it with
 * the transaction and carries it into an edit's correction, so the source still belongs to the
 * transaction after its amount was fixed.
 *
 * @param sourceId the receipt's, the recurring rule's or the import's id, in the module that owns it
 */
public record TransactionOrigin(Kind kind, UUID sourceId) {

    public enum Kind {
        RECEIPT,
        RECURRING_RULE,
        IMPORT
    }
}
