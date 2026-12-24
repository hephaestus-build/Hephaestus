package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooksRestoredEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Reads what a connection missed while its webhook did not deliver, or while its credential did not work. If the sync
 * cannot start yet, as while another one runs, the event stays in the publication registry, which delivers it again after
 * a growing wait.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class WebhookGapSync {
    private final SyncStatusService syncs;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionWebhooksRestoredEvent restored) {
        syncMissedChanges(restored.workspaceId(), restored.connectionId());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionAccessRestoredEvent restored) {
        syncMissedChanges(restored.workspaceId(), restored.connectionId());
    }

    private void syncMissedChanges(long workspaceId, long connectionId) {
        try {
            syncs.syncMissedChanges(workspaceId, connectionId);
        } catch (SyncJobConflictException | TaskRejectedException | DataAccessException later) {
            throw later;
        } catch (RuntimeException failure) {
            // The next scheduled sync reads the same changes.
            log.warn(
                    "Sync after a gap did not start: workspaceId={}, connectionId={}, failure={}",
                    workspaceId,
                    connectionId,
                    failure.getClass().getSimpleName());
        }
    }
}
