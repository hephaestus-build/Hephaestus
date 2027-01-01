package de.tum.cit.aet.hephaestus.context.sync.api;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.context.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;

/** A first read discovers the repositories. A later one reads what the connection missed during a gap. */
@Component
@Slf4j
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionSync {
    /** A provider that answers again can end the gap of many workspaces at once. */
    private static final int READS_OF_A_GAP = 4;

    private final SyncStatusService syncs;
    private final Semaphore gapReads = new Semaphore(READS_OF_A_GAP);

    @Async("monitoringExecutor")
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionAccessRestoredEvent event) {
        // This limit applies to gap requests. A stored sync waits for its own worker after this listener queues it.
        boolean readsGap = !event.initial() && event.readAfter() != null;
        if (readsGap && !gapReads.tryAcquire()) {
            throw new TaskRejectedException("Too many syncs after a gap already run");
        }
        try {
            syncs.syncAfterConnection(event);
        } catch (SyncJobConflictException
                | TaskRejectedException
                | DataAccessException
                | TransactionException
                | MaintenanceInProgressException later) {
            throw later;
        } catch (EntityNotFoundException | SyncStateConflictException ended) {
            // The workspace or the provider paused, or the connection ended, before admission. The end of a pause
            // starts a sync. A busy job instead leaves the fact open.
        } catch (RuntimeException failure) {
            log.warn(
                    "Sync could not start: workspaceId={}, connectionId={}, failure={}",
                    event.workspaceId(),
                    event.connectionId(),
                    failure.getClass().getSimpleName());
        } finally {
            if (readsGap) gapReads.release();
        }
    }
}
