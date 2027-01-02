package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The connections whose credential reads a GitHub repository. */
@Component
@RequiredArgsConstructor
class ConnectedRepositoryScopes implements RepositoryScopeProvider {
    private final ConnectedRepositoryRepository connected;
    private final ActiveConnections connections;

    @Override
    public Map<Long, List<Scope>> getActiveScopesForRepositories(long serverId, Collection<Long> repositoryNativeIds) {
        if (repositoryNativeIds.isEmpty()) return Map.of();
        var usable = new HashMap<Long, Boolean>();
        var scopes = new HashMap<Long, List<Scope>>();
        for (var row : connected.activeScopes(serverId, repositoryNativeIds.toArray(Long[]::new))) {
            var scope = new Scope(row.workspaceId(), row.connectionId());
            if (usable.computeIfAbsent(
                    scope.connectionId(),
                    _ -> OrganizationJobs.workspace(scope.workspaceId()).call(() -> usable(scope))))
                scopes.computeIfAbsent(row.nativeId(), _ -> new ArrayList<>()).add(scope);
        }
        return scopes;
    }

    private boolean usable(Scope scope) {
        return connections
                .findForRequests(scope.workspaceId(), scope.connectionId())
                .filter(ConnectedRepositoryScopes::answers)
                .isPresent();
    }

    private static boolean answers(ActiveConnection connection) {
        return !connection.paused() && !connection.has(ConnectionProblemType.CREDENTIAL_REFUSED);
    }
}
