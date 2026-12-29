package de.tum.cit.aet.hephaestus.work.scm.workspace;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

// A workspace without an organization has no teams; callers must never treat an empty scope as unrestricted.
@Service
public class WorkspaceTeamScopeResolver {
    public Optional<WorkspaceTeamScope> resolve(@Nullable Long organizationId) {
        return Optional.ofNullable(organizationId).map(WorkspaceTeamScope::new);
    }
}
