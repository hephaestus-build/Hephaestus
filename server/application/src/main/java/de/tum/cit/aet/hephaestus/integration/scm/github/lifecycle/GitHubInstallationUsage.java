package de.tum.cit.aet.hephaestus.integration.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The last holder can be a disconnected workspace. Only a source still in use or its own redelivery can end it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationUsage {
    static final String PROVIDER_UNINSTALLED = "PROVIDER_UNINSTALLED";

    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionQueries.SourceRemoval connections;

    Optional<Long> workspaceForRemoval(long installationId) {
        return workspaces
                .findStateByInstallationId(installationId)
                .filter(state -> !Workspace.WorkspaceStatus.PURGED.name().equals(state.status()))
                .map(WorkspaceSummaryQuery.WorkspaceState::id)
                .filter(id -> endsWorkspace(id, installationId));
    }

    boolean endsWorkspace(long workspaceId, long installationId) {
        return connections.endsWorkspaceSource(
                ref(workspaceId, installationId), PROVIDER_UNINSTALLED, correlation(installationId));
    }

    static IntegrationRef ref(long workspaceId, long installationId) {
        return new IntegrationRef(IntegrationKind.GITHUB, workspaceId, Long.toString(installationId));
    }

    static String correlation(long installationId) {
        return "provider-uninstall-github-" + installationId;
    }
}
