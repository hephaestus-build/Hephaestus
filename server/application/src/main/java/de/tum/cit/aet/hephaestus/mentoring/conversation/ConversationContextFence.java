package de.tum.cit.aet.hephaestus.mentoring.conversation;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Orders a change to what a workspace's turns may read against the turns' handoffs that are in flight. An eraser holds
 * it exclusively from before it selects what it erases until it commits, and its revocation commits with it. A handoff
 * shares it, so the eraser waits for it and then sees what it wrote, and a handoff after the commit finds its sandbox
 * revoked. The place of this lock among the others is in {@code docs/contributor/transactions.mdx} § Lock in one order.
 *
 * <p>A turn's model call retries a busy fence for about two minutes, so an exclusive hold stays well under that. Each
 * hold is timed from its first lock to the end of its transaction, and a hold past the target is logged.
 */
@Slf4j
@Component
public class ConversationContextFence {

    /** The longest exclusive hold that stays well inside a turn's retries of a busy model call. */
    private static final Duration HOLD_TARGET = Duration.ofSeconds(30);

    /** Half a turn's retries of a busy model call: a longer hold can fail turns, and its alert fires. */
    private static final Duration HOLD_ALERT = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final Timer holds;

    public ConversationContextFence(JdbcClient jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        this.holds = Timer.builder("conversation.context.fence.hold")
                .description("Time a transaction held a workspace's conversation context fence exclusively")
                .serviceLevelObjectives(Duration.ofSeconds(1), Duration.ofSeconds(10), HOLD_TARGET, HOLD_ALERT)
                .register(registry);
    }

    /**
     * Holds the fence of each workspace exclusively, in id order, until the transaction ends. The caller takes it after
     * its own account, request and integration rows, and before any other row of the order.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclude(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return;
        workspaceIds.stream().distinct().sorted().forEach(this::lock);
        timeTheHold(workspaceIds);
    }

    /**
     * {@link #exclude} for one workspace, without waiting. A caller that a person waits for takes it, so that a lock
     * timeout on the fence never rolls back what the person asked for.
     *
     * @return {@code false} while another transaction holds the fence, an eraser or a turn that shares it: the caller
     *     defers what needs it
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryExclude(long workspaceId) {
        if (!answer("SELECT pg_try_advisory_xact_lock(hashtextextended(:key, 0))", workspaceId)) return false;
        timeTheHold(List.of(workspaceId));
        return true;
    }

    /** Whether this transaction holds the workspace's fence exclusively: a shared hold does not count. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean heldExclusively(long workspaceId) {
        // PostgreSQL shows a bigint key as its high half in classid and its low half in objid, with objsubid = 1.
        return answer("""
                SELECT EXISTS (SELECT 1 FROM pg_locks l
                               WHERE l.locktype = 'advisory' AND l.pid = pg_backend_pid() AND l.granted
                                 AND l.mode = 'ExclusiveLock' AND l.objsubid = 1
                                 AND ((l.classid::bigint << 32) | l.objid::bigint) = hashtextextended(:key, 0))
                """, workspaceId);
    }

    /**
     * Shares the workspace's fence until the transaction ends, without waiting.
     *
     * @return {@code false} while an eraser holds or waits for it: the caller refuses and asks for a retry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryShare(long workspaceId) {
        return answer("SELECT pg_try_advisory_xact_lock_shared(hashtextextended(:key, 0))", workspaceId);
    }

    private void timeTheHold(Collection<Long> workspaceIds) {
        // Times the transaction once, from its first exclusive lock. A nested transaction has its own synchronizations.
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getSynchronizations().stream()
                        .anyMatch(HoldTimer.class::isInstance)) return;
        TransactionSynchronizationManager.registerSynchronization(new HoldTimer(System.nanoTime(), workspaceIds));
    }

    private void lock(long workspaceId) {
        jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) locked")
                .param("key", key(workspaceId))
                .query(Integer.class)
                .single();
    }

    private boolean answer(String sql, long workspaceId) {
        return jdbc.sql(sql).param("key", key(workspaceId)).query(Boolean.class).single();
    }

    private static String key(long workspaceId) {
        return "conversation-context:" + workspaceId;
    }

    private final class HoldTimer implements TransactionSynchronization {
        private final long started;
        private final String workspaces;

        private HoldTimer(long started, Collection<Long> workspaceIds) {
            this.started = started;
            this.workspaces = workspaceIds.toString();
        }

        @Override
        public void afterCompletion(int status) {
            Duration held = Duration.ofNanos(System.nanoTime() - started);
            holds.record(held);
            if (held.compareTo(HOLD_TARGET) > 0)
                log.warn(
                        "Held the conversation context fence too long: workspaces={}, heldMs={}",
                        workspaces,
                        held.toMillis());
        }
    }
}
