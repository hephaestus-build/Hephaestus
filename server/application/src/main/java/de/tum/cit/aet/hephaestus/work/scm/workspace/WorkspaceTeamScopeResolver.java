package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.OrganizationScope;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// An absent synced organization means no teams; callers must never treat an empty scope as unrestricted.
@Service
public class WorkspaceTeamScopeResolver {

    private final WorkspaceOrganizationLookup organizations;

    public WorkspaceTeamScopeResolver(WorkspaceOrganizationLookup organizations) {
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public Optional<WorkspaceTeamScope> resolve(Workspace workspace) {
        if (workspace == null || workspace.getId() == null) {
            return Optional.empty();
        }
        return resolveScope(workspace.getOrganizationId());
    }

    @Transactional(readOnly = true)
    public Optional<WorkspaceTeamScope> resolve(OrganizationScope scope) {
        return resolveScope(scope.organizationId());
    }

    private Optional<WorkspaceTeamScope> resolveScope(@Nullable Long organizationId) {
        return organizations
                .find(organizationId)
                .map(organization -> new WorkspaceTeamScope(organization.getLogin(), organization.getProviderId()));
    }
}
