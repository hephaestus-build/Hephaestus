package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryScopeFilter;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Adapter that bridges the workspace's scope filter to the work.scm SPI.
 * <p>
 * This allows the work.scm module (specifically {@code work.integrations.github.common.ProcessingContextFactory})
 * to apply repository filtering without directly depending on workspace internals.
 */
@Component
public class WorkspaceRepositoryScopeFilterAdapter implements RepositoryScopeFilter {

    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final RepositoryToMonitorRepository monitors;

    public WorkspaceRepositoryScopeFilterAdapter(
            WorkspaceScopeFilter workspaceScopeFilter, RepositoryToMonitorRepository monitors) {
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.monitors = monitors;
    }

    @Override
    public boolean isRepositoryAllowed(String nameWithOwner, @Nullable Long nativeId) {
        return workspaceScopeFilter.isGitHubRepositoryAllowed(nameWithOwner, nativeId);
    }

    @Override
    public boolean isRepositoryMonitored(Long scopeId, Long repositoryId) {
        return !monitors.findByWorkspaceIdAndSourceRepositoryId(scopeId, repositoryId)
                .isEmpty();
    }

    @Override
    public boolean isActive() {
        return workspaceScopeFilter.isActive();
    }
}
