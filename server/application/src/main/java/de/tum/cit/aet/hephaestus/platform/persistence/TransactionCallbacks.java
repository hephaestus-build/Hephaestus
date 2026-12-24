package de.tum.cit.aet.hephaestus.platform.persistence;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Side effects that wait for the end of the transaction that asked for them. */
public final class TransactionCallbacks {

    private TransactionCallbacks() {}

    /**
     * Run {@code action} once the current transaction has actually committed, or immediately when
     * there is no transaction to wait for. A caller for which "no transaction" is an error — one whose
     * side effect would otherwise react to a row that may never land — must check that itself first.
     *
     * <p>{@link TransactionSynchronization} has no abstract method, so this cannot be a lambda.
     */
    public static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /**
     * Run {@code action} once the current transaction has ended, also when it rolled back, or immediately when there
     * is no transaction. The connection of the ended transaction is still bound then, so an {@code action} that uses
     * the database needs a new transaction of its own.
     */
    public static void afterCompletion(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                action.run();
            }
        });
    }
}
