package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads Outline for a sync job. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineIntegrationSyncRunner implements IntegrationSyncRunner {

    private final DocumentRequests access;
    private final OutlineDocumentSyncService syncService;
    private final OutlineCollectionRepository collectionRepository;
    private final String cron;

    public OutlineIntegrationSyncRunner(
            DocumentRequests access,
            OutlineDocumentSyncService syncService,
            OutlineCollectionRepository collectionRepository,
            @Value("${hephaestus.integration.outline.sync.cron}") String cron) {
        this.access = access;
        this.syncService = syncService;
        this.collectionRepository = collectionRepository;
        this.cron = cron;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Optional<String> schedule() {
        return Optional.of(cron);
    }

    @Override
    public boolean sourcesWait(long workspaceId, long connectionId) {
        return collectionRepository.existsWaiting(workspaceId, connectionId);
    }

    /**
     * Outline infers upstream deletion by absence: a clean full enumeration of a collection tombstones the
     * mirrored documents it did not list. {@code type} is therefore forwarded, not dropped — that inference
     * is {@code RECONCILIATION}-only, the same rule the SCM sweeps obey, so an {@code INITIAL} run populates
     * the mirror without ever tombstoning against a mirror it is still building.
     */
    @Override
    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle, SyncJobType type) {
        read(ref, handle, grant -> syncService.syncWorkspace(grant, handle, type, EventSteps.untracked()));
    }

    @Override
    public void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        read(ref, handle, grant -> syncService.syncPendingCollections(grant, handle));
    }

    private void read(WorkspaceConnectionRef ref, SyncExecutionHandle handle, Consumer<DocumentGrant> body) {
        // A job names the row it was requested for. Admit it against that exact row when it reaches Outline.
        access.find(ref)
                .ifPresentOrElse(
                        body,
                        () -> handle.reportWarnings(SyncProgress.ofResource(
                                SyncPhase.CONNECTION, "Connection context is unavailable.", null, null, null)));
        if (handle.isCancellationRequested()) {
            handle.reportCancelled();
        }
    }
}
