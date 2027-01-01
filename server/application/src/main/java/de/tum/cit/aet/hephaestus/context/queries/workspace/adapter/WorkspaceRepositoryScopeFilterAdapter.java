package de.tum.cit.aet.hephaestus.context.queries.workspace.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Adapter that bridges the workspace's scope filter to the context.entities.items.scm SPI.
 * <p>
 * This allows the context.entities.items.scm module (specifically {@code context.integrations.github.entities.items.common.ProcessingContextFactory})
 * to apply repository filtering without directly depending on workspace internals.
 */
@Component
public class WorkspaceRepositoryScopeFilterAdapter implements RepositoryScopeFilter {

    private final WorkspaceScopeFilter workspaceScopeFilter;

    public WorkspaceRepositoryScopeFilterAdapter(WorkspaceScopeFilter workspaceScopeFilter) {
        this.workspaceScopeFilter = workspaceScopeFilter;
    }

    @Override
    public boolean isRepositoryAllowed(String nameWithOwner, @Nullable Long nativeId) {
        return workspaceScopeFilter.isGitHubRepositoryAllowed(nameWithOwner, nativeId);
    }

    @Override
    public boolean isActive() {
        return workspaceScopeFilter.isActive();
    }
}
