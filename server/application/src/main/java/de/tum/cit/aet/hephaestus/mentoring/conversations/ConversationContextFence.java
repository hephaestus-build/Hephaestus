package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogKey;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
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
@Component
public class ConversationContextFence {

    private static final MentoringLog LOG = MentoringLog.of(ConversationContextFence.class);

    private final ConversationContextLockRepository locks;
    private final ConversationMeters meters;

    ConversationContextFence(ConversationContextLockRepository locks, MeterRegistry registry) {
        this.locks = locks;
        this.meters = new ConversationMeters(registry);
    }

    /**
     * Holds the fence of each workspace exclusively, in id order, until the transaction ends. The caller takes it after
     * its own account, request and integration rows, and before any other row of the order.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclude(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return;
        workspaceIds.stream().distinct().sorted().forEach(locks::lock);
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
        if (!locks.tryLock(workspaceId)) return false;
        timeTheHold(List.of(workspaceId));
        return true;
    }

    /** Whether this transaction holds the workspace's fence exclusively: a shared hold does not count. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean heldExclusively(long workspaceId) {
        return locks.holdsLock(workspaceId);
    }

    /**
     * Shares the workspace's fence until the transaction ends, without waiting.
     *
     * @return {@code false} while an eraser holds or waits for it: the caller refuses and asks for a retry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryShare(long workspaceId) {
        return locks.tryShare(workspaceId);
    }

    private void timeTheHold(Collection<Long> workspaceIds) {
        // Times the transaction once, from its first exclusive lock. A nested transaction has its own synchronizations.
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getSynchronizations().stream()
                        .anyMatch(HoldTimer.class::isInstance)) return;
        TransactionSynchronizationManager.registerSynchronization(new HoldTimer(System.nanoTime(), workspaceIds));
    }

    private final class HoldTimer implements TransactionSynchronization {
        private final long started;
        private final List<Long> workspaces;

        private HoldTimer(long started, Collection<Long> workspaceIds) {
            this.started = started;
            this.workspaces = List.copyOf(workspaceIds);
        }

        @Override
        public void afterCompletion(int status) {
            Duration held = Duration.ofNanos(System.nanoTime() - started);
            meters.fenceHeld(held);
            if (held.compareTo(ConversationMeters.HOLD_TARGET) <= 0) return;
            for (long workspace : workspaces)
                LOG.warn(
                        MentoringLogEvent.CONTEXT_FENCE_HELD,
                        MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspace),
                        MentoringLogField.of(MentoringLogKey.DURATION, held));
        }
    }
}
