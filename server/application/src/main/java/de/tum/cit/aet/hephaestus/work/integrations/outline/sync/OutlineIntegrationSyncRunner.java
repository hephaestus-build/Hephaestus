package de.tum.cit.aet.hephaestus.work.integrations.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads Outline for a sync job. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineIntegrationSyncRunner implements IntegrationSyncRunner {

    private final Outline access;
    private final OutlineDocumentSyncService syncService;
    private final OutlineCollectionRepository collectionRepository;
    private final String cron;

    public OutlineIntegrationSyncRunner(
            Outline access,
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
    public String schedule() {
        return cron;
    }

    @Override
    public boolean sourcesWait(long workspaceId, long connectionId) {
        return collectionRepository.existsWaiting(workspaceId, connectionId);
    }

    /** Only reconciliation can remove vanished documents. An initial run still builds the mirror. */
    @Override
    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        read(
                ref,
                handle,
                grant -> syncService.syncWorkspace(
                        grant,
                        handle,
                        handle.firstRead() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION,
                        EventSteps.untracked()));
    }

    @Override
    public void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        read(ref, handle, grant -> syncService.syncPendingCollections(grant, handle));
    }

    private void read(WorkspaceConnectionRef ref, SyncExecutionHandle handle, Consumer<Access> body) {
        // A job names the row it was requested for. Admit it against that exact row when it reaches Outline.
        access.access(ref.workspaceId(), ref.connectionId())
                .filter(grant -> ref.kind().equals(kind()))
                .filter(grant -> ref.providerAccountId() == null
                        || ref.providerAccountId().equals(grant.teamId()))
                .ifPresentOrElse(
                        body,
                        () -> handle.reportWarnings(SyncProgress.ofResource(
                                SyncPhase.CONNECTION, "Connection context is unavailable.", null, null, null)));
        if (handle.isCancellationRequested()) {
            handle.reportCancelled();
        }
    }
}
