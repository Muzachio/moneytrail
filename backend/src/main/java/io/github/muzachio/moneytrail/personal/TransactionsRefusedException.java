package io.github.muzachio.moneytrail.personal;

import io.github.muzachio.moneytrail.shared.DomainException;

/**
 * One of the transactions given to {@link PersonalTransactions#recordAll} cannot be recorded, so none
 * was. It never reaches a client: the module that asked knows what the transaction was made from.
 */
public final class TransactionsRefusedException extends RuntimeException {

    private final int index;
    private final String code;

    public TransactionsRefusedException(int index, DomainException refusal) {
        super("Transaction " + index + " was refused with " + refusal.code(), refusal);
        this.index = index;
        this.code = refusal.code();
    }

    /** The place of the refused transaction in the list, from 0. */
    public int index() {
        return index;
    }

    /** The code {@link PersonalTransactions#record} would have refused it with. */
    public String code() {
        return code;
    }
}
