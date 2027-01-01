package de.tum.cit.aet.hephaestus.context.queries.workspace.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextExecutor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceSyncContextProvider implements SyncContextProvider {

    @Override
    public void setContext(SyncContext context) {
        if (context == null) {
            WorkspaceContextHolder.clearContext();
            return;
        }

        // Convert SyncContext to WorkspaceContext
        // For sync operations, we use empty roles since this is a system operation
        WorkspaceContext workspaceContext = new WorkspaceContext(
                context.scopeId(),
                context.slug(),
                context.displayName(),
                null, // accountType not needed for sync operations
                context.installationId(),
                Set.of() // No roles for system sync operations
                );

        WorkspaceContextHolder.setContext(workspaceContext);
    }

    @Override
    public void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    @Override
    public Runnable wrapWithContext(Runnable runnable) {
        return WorkspaceContextExecutor.wrap(runnable);
    }
}
