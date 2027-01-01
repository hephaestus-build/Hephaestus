package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Runs a purge in a transaction of its own, and again when PostgreSQL rolls it back to end a deadlock. The removals at
 * the providers have committed by then, so a purge that gave up would leave a workspace without its connections.
 */
final class WorkspacePurgeTransaction {

    private static final Logger log = LoggerFactory.getLogger(WorkspacePurgeTransaction.class);

    /** Not a lock timeout: that purge has waited for its whole bound already, and an owner may wait for the answer. */
    private static final RetryPolicy DEADLOCKS = RetryPolicy.builder()
            .predicate(TransientFailures::isDeadlock)
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .jitter(Duration.ofMillis(50))
            .build();

    private final TransactionOperations transactions;

    WorkspacePurgeTransaction(TransactionOperations transactions) {
        this.transactions = transactions;
    }

    <T> T execute(long workspaceId, TransactionCallback<T> purge) {
        var retry = new RetryTemplate(DEADLOCKS);
        retry.setRetryListener(new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> rolledBack, RetryState state) {
                log.warn(
                        "Workspace purge repeats: reason=deadlock, workspaceId={}, attempt={}",
                        workspaceId,
                        state.getRetryCount());
            }
        });
        return Objects.requireNonNull(retry.invoke(() -> transactions.execute(purge)));
    }
}
