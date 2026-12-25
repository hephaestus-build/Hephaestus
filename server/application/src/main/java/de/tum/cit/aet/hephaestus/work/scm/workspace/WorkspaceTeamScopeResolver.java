package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Optional;
import org.springframework.stereotype.Service;

// A workspace without an organization has no teams; callers must never treat an empty scope as unrestricted.
@Service
public class WorkspaceTeamScopeResolver {
    public Optional<WorkspaceTeamScope> resolve(Workspace workspace) {
        return Optional.ofNullable(workspace.getOrganizationId()).map(WorkspaceTeamScope::new);
    }
}
