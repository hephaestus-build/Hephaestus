package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncStateConflictException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** A first read discovers the repositories. A later one reads what the connection missed during a gap. */
@Component
@Slf4j
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionSync {
    private final SyncStatusService syncs;

    @Async("monitoringExecutor")
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionAccessRestoredEvent event) {
        try {
            syncs.syncAfterConnection(event);
        } catch (SyncJobConflictException
                | TaskRejectedException
                | DataAccessException
                | MaintenanceInProgressException later) {
            throw later;
        } catch (EntityNotFoundException | SyncStateConflictException ended) {
            // The workspace paused or the connection ended before admission. A busy job instead leaves the fact open.
        } catch (RuntimeException failure) {
            log.warn(
                    "Sync could not start: workspaceId={}, connectionId={}, failure={}",
                    event.workspaceId(),
                    event.connectionId(),
                    failure.getClass().getSimpleName());
        }
    }
}
