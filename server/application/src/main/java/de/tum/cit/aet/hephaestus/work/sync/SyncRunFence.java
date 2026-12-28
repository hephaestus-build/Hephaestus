package de.tum.cit.aet.hephaestus.work.sync;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refuses a page of a server that lost its job. The hold is bound to the thread that runs the job, so a runner that
 * stores on other threads must hand it on.
 */
@Component
@RequiredArgsConstructor
public class SyncRunFence {
    private static final ScopedValue<Hold> HOLD = ScopedValue.newInstance();

    private final SyncRunRepository runs;

    /** The workspace and connection that the job reads. */
    public record RunConnection(long workspaceId, long connectionId) {}

    private record Hold(RunConnection connection, long jobId, UUID value) {}

    static void run(SyncJob job, UUID hold, Runnable body) {
        ScopedValue.where(
                        HOLD,
                        new Hold(new RunConnection(job.getWorkspaceId(), job.getConnectionId()), job.getId(), hold))
                .run(body);
    }

    /** The connection of the job that this thread runs, if any. */
    public Optional<RunConnection> heldConnection() {
        return HOLD.isBound() ? Optional.of(HOLD.get().connection()) : Optional.empty();
    }

    /**
     * Call it in the transaction of each page, after the share of the connection. No server takes the job before that
     * transaction ends. It does nothing outside a job, such as for a webhook.
     *
     * @throws SyncRunLostException if another server can have the job, so that the page rolls back and the runner stops
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void check() {
        if (HOLD.isBound()) checkHold(HOLD.get());
    }

    private void checkHold(Hold hold) {
        if (runs.shareHold(hold.jobId(), hold.value()).isEmpty()) throw new SyncRunLostException(hold.jobId());
    }
}
