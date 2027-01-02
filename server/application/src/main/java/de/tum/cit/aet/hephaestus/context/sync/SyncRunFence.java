package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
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

    private final ActiveConnections sources;

    /** A credential can be renewed during a job. A disconnect ends the run even on the same server. */
    public record RunConnection(long workspaceId, long connectionId, IntegrationKind kind, long generation) {}

    /** A read must not follow the workspace to another source between pages. */
    public static void requireSource(long workspaceId, ConnectionFencingToken token) {
        if (!HOLD.isBound()) return;
        var run = HOLD.get().connection();
        if (run.workspaceId() != workspaceId
                || run.connectionId() != token.connectionId()
                || !run.kind().equals(token.kind())
                || run.generation() != token.lifecycleGeneration()) throw new ConnectionEndedException(workspaceId);
    }

    public static void requireTarget(long workspaceId, long connectionId) {
        if (!HOLD.isBound()) return;
        var run = HOLD.get().connection();
        if (run.workspaceId() != workspaceId || run.connectionId() != connectionId)
            throw new ConnectionEndedException(workspaceId);
    }

    private record Hold(RunConnection connection, long jobId, UUID value) {}

    static void run(SyncJob job, long generation, UUID hold, Runnable body) {
        ScopedValue.where(
                        HOLD,
                        new Hold(
                                new RunConnection(
                                        job.getWorkspaceId(), job.getConnectionId(), job.getKind(), generation),
                                job.getId(),
                                hold))
                .run(body);
    }

    /** The connection of the job that this thread runs, if any. */
    public Optional<RunConnection> heldConnection() {
        return current();
    }

    /** Source selection for sync adapters that also serve reads outside a job. */
    public static Optional<RunConnection> current() {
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
        var run = hold.connection();
        if (run.kind().family() == IntegrationFamily.SCM) {
            var active = sources.findActive(run.workspaceId(), run.connectionId())
                    .orElseThrow(() -> new ConnectionEndedException(run.workspaceId()));
            requireSource(run.workspaceId(), active.fencingToken());
        }
        if (runs.shareHold(hold.jobId(), hold.value(), run.workspaceId()).isEmpty())
            throw new SyncRunLostException(hold.jobId());
    }
}
