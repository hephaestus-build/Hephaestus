package de.tum.cit.aet.hephaestus.context.sync.activity;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Records the last event that the inbox completed for a workspace connection.
 *
 * <p>The delivery names its connection. A later connection of the same kind cannot inherit this event.
 *
 * <p><b>Must never throw into the caller</b> — this runs after the consumer already ACKed the
 * message; any failure here is swallowed and logged, never allowed to affect ACK/NAK semantics.
 */
@Service
public class ConnectionActivityRecorder {

    private static final Logger log = LoggerFactory.getLogger(ConnectionActivityRecorder.class);

    /** At most one DB write per connection per this window, regardless of message volume. */
    static final Duration WRITE_THROTTLE = Duration.ofSeconds(15);

    private final ConnectionLocks locks;
    private final ConnectionActivityRepository activityRepository;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    private final ConcurrentHashMap<Long, Instant> lastWriteAtByConnection = new ConcurrentHashMap<>();

    public ConnectionActivityRecorder(
            ConnectionLocks locks,
            ConnectionActivityRepository activityRepository,
            Clock clock,
            TransactionTemplate transactionTemplate) {
        this.locks = locks;
        this.activityRepository = activityRepository;
        this.clock = clock;
        this.transactionTemplate = transactionTemplate;
    }

    @EventListener
    public void recordEventProcessed(Event.Processed event) {
        Long connectionId = event.connectionId();
        if (connectionId == null) return;
        try {
            OrganizationJobs.workspace(event.workspaceId())
                    .run(() -> transactionTemplate.executeWithoutResult(
                            status -> doRecord(event.workspaceId(), connectionId)));
        } catch (Exception e) {
            log.warn(
                    "Failed to record connection activity: workspaceId={}, kind={}, eventType={}, error.type={}",
                    event.workspaceId(),
                    sanitizeForLog(event.tool()),
                    sanitizeForLog(event.name()),
                    e.getClass().getName());
        }
    }

    private void doRecord(long workspaceId, long connectionId) {
        Instant now = clock.instant();
        if (!claimWriteSlot(connectionId, now)) {
            return;
        }
        try {
            // A purge waits for this write or prevents it.
            if (!locks.shareActive(workspaceId, connectionId)) {
                releaseWriteSlot(connectionId, now);
                return;
            }
            activityRepository.upsertActivity(connectionId, workspaceId, now);
        } catch (RuntimeException e) {
            // Release the slot we just claimed so a failed write doesn't throttle the retry for the full
            // window — otherwise a transient DB blip would blank liveness until the next event 15s later.
            releaseWriteSlot(connectionId, now);
            throw e;
        }
    }

    /**
     * Atomically claims the write slot for {@code connectionId} if the last write is outside {@link
     * #WRITE_THROTTLE} (or there was none). Uses {@link ConcurrentHashMap#compute} so two concurrent
     * callers for the same connection can't both observe a stale timestamp and both write.
     */
    private boolean claimWriteSlot(Long connectionId, Instant now) {
        AtomicReference<Boolean> claimed = new AtomicReference<>(Boolean.FALSE);
        lastWriteAtByConnection.compute(connectionId, (id, lastWriteAt) -> {
            if (lastWriteAt != null && Duration.between(lastWriteAt, now).compareTo(WRITE_THROTTLE) < 0) {
                claimed.set(Boolean.FALSE);
                return lastWriteAt;
            }
            claimed.set(Boolean.TRUE);
            return now;
        });
        return Boolean.TRUE.equals(claimed.get());
    }

    /** Undo a claim whose write failed — only if no later write already moved the slot past {@code claimedAt}. */
    private void releaseWriteSlot(Long connectionId, Instant claimedAt) {
        lastWriteAtByConnection.compute(connectionId, (id, current) -> claimedAt.equals(current) ? null : current);
    }
}
