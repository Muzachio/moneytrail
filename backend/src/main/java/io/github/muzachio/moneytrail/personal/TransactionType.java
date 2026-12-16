package io.github.muzachio.moneytrail.personal;

/**
 * What a personal transaction is. A transfer moves money between two of the person's own accounts, so
 * it is neither spending nor income, and has no category.
 */
public enum TransactionType {
    EXPENSE,
    INCOME,
    TRANSFER
}
