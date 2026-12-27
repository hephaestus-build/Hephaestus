package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Writes how the body of a job of this server ended. */
@RequiredArgsConstructor
class SyncJobOutcomes {
    private static final Logger log = LoggerFactory.getLogger(SyncJobOutcomes.class);

    private static final int ERROR_SUMMARY_MAX_LENGTH = 2000;

    private final SyncJobRepository jobs;
    private final SyncRunRepository runs;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;

    /**
     * Outcomes that the database refused to record, such as while a migration held the table past the lock timeout.
     * The heartbeat records them again, so a PENDING job that never ran frees its connection's slot within a minute,
     * not at the abandonment threshold.
     */
    private final Map<Long, Unsettled> unsettled = new ConcurrentHashMap<>();

    private record Unsettled(SyncJobStatus status, @Nullable String summary, SyncJobHandle handle) {}

    /** If the database refuses this write, another server takes the job after its missed heartbeats. */
    void release(SyncJobService.Started started) {
        SyncJob job = started.job();
        UUID hold = Objects.requireNonNull(started.handle().hold());
        try {
            transactions.executeWithoutResult(status -> {
                if (runs.release(job.getId(), hold) == 1) publish(job, SyncStateChangedEvent.Scope.JOB);
            });
        } catch (DataAccessException | TransactionException e) {
            log.warn("Sync job {} not released: {}", job.getId(), e.getClass().getName());
        }
    }

    boolean isUnsettled(long jobId) {
        return unsettled.containsKey(jobId);
    }

    void retryUnsettled() {
        unsettled.forEach((jobId, outcome) -> {
            try {
                end(jobId, outcome.status(), outcome.summary(), outcome.handle());
                unsettled.remove(jobId);
            } catch (DataAccessException | TransactionException e) {
                log.warn(
                        "Sync job {} outcome still not recorded: {}",
                        jobId,
                        e.getClass().getName());
            }
        });
    }

    /** {@link #end}, and when the database refuses the write, a retry at the next heartbeat. */
    void settle(long jobId, SyncJobStatus status, @Nullable String summary, SyncJobHandle handle) {
        try {
            end(jobId, status, summary, handle);
        } catch (DataAccessException | TransactionException e) {
            unsettled.put(jobId, new Unsettled(status, summary, handle));
            log.warn(
                    "Sync job {} outcome not recorded, retried at the next heartbeat: {}",
                    jobId,
                    e.getClass().getName());
        }
    }

    /**
     * Writes {@code status} as the job's terminal outcome, compare-and-set against the ACTIVE statuses
     * so a late writer can never overwrite a row that already finished.
     *
     * <p>Deliberately does <em>not</em> consult {@code cancel_requested}: per {@link SyncJobService#executeBody}'s one
     * rule, the caller has already folded the runner's own {@link SyncJobHandle#reportCancelled()} into
     * {@code status}, and a cancel request that the runner never honored must not rewrite the outcome
     * it did report.
     */
    void end(long jobId, SyncJobStatus status, @Nullable String errorSummary, SyncJobHandle handle) {
        transactions.executeWithoutResult(txStatus -> {
            int updated = jobs.completeActiveJob(
                    jobId,
                    handle.hold(),
                    status,
                    errorSummary == null ? null : truncate(errorSummary),
                    handle.currentItemsProcessed(),
                    handle.currentItemsTotal(),
                    handle.terminalProgressDetail(status),
                    SyncJobStatus.ACTIVE);
            if (updated == 0) {
                log.warn("Sync job {} was no longer active at completion (attempted {})", jobId, status);
                return;
            }
            SyncJob job = jobs.findById(jobId).orElse(null);
            if (job == null) {
                return;
            }
            publish(job, SyncStateChangedEvent.Scope.JOB);
            publish(job, SyncStateChangedEvent.Scope.RESOURCES);
        });
    }

    private void publish(SyncJob job, SyncStateChangedEvent.Scope scope) {
        events.publishEvent(
                new SyncStateChangedEvent(job.getWorkspaceId(), job.getConnectionId(), job.getKind(), scope));
    }

    /**
     * Builds the {@code error_summary} value. The message is vendor-controlled and this string is
     * persisted, then rendered to admins and echoed into logs — so it goes through
     * {@link LoggingUtils#sanitizeForLog} to strip control characters and ANSI escapes rather than
     * trusting the vendor not to embed them.
     */
    static String summarize(Exception e) {
        String message = e.getMessage();
        return (e.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + LoggingUtils.sanitizeForLog(message)));
    }

    private static String truncate(String s) {
        return s.length() <= ERROR_SUMMARY_MAX_LENGTH ? s : s.substring(0, ERROR_SUMMARY_MAX_LENGTH);
    }
}
