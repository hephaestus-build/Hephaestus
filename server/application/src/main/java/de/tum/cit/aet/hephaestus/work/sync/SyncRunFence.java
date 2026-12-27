package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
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
    private final WorkspaceLocks workspaces;
    private final ConnectionLocks connections;

    private record Hold(long workspaceId, long connectionId, long jobId, UUID value) {}

    static void run(SyncJob job, UUID hold, Runnable body) {
        ScopedValue.where(HOLD, new Hold(job.getWorkspaceId(), job.getConnectionId(), job.getId(), hold))
                .run(body);
    }

    /** For a separate progress write that does not already share the connection of a page. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkWithConnection() {
        if (!HOLD.isBound()) return;
        Hold hold = HOLD.get();
        if (!workspaces.holdActive(hold.workspaceId())
                || !connections.shareActive(hold.workspaceId(), hold.connectionId())) {
            throw new ConnectionEndedException(hold.workspaceId());
        }
        checkHold(hold);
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
