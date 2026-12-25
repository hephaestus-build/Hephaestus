package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs a full Outline reconcile through the shared sync-job template. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineIntegrationSyncRunner implements IntegrationSyncRunner {

    private final OutlineDocumentSyncScheduler syncScheduler;

    public OutlineIntegrationSyncRunner(OutlineDocumentSyncScheduler syncScheduler) {
        this.syncScheduler = syncScheduler;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    /**
     * Outline infers upstream deletion by absence: a clean full enumeration of a collection tombstones the
     * mirrored documents it did not list. {@code type} is therefore forwarded, not dropped — that inference
     * is {@code RECONCILIATION}-only, the same rule the SCM sweeps obey, so an {@code INITIAL} run populates
     * the mirror without ever tombstoning against a mirror it is still building.
     */
    @Override
    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle, SyncJobType type) {
        syncScheduler.syncWorkspaceNow(ref, handle, type);
        if (handle.isCancellationRequested()) {
            handle.reportCancelled();
        }
    }
}
