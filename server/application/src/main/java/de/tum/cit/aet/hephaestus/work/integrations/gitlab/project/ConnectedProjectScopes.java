package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryScopeProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The connections whose token reads a GitLab project. */
@Component
@RequiredArgsConstructor
class ConnectedProjectScopes implements RepositoryScopeProvider {
    private final ConnectedProjectRepository connected;
    private final ActiveConnections connections;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, List<Scope>> getActiveScopesForRepositories(
            long providerId, Collection<Long> repositoryNativeIds) {
        if (repositoryNativeIds.isEmpty()) return Map.of();
        var usable = new HashMap<Long, Boolean>();
        var scopes = new HashMap<Long, List<Scope>>();
        for (var row : connected.findActiveByNativeIds(providerId, repositoryNativeIds)) {
            var scope = new Scope(row.getWorkspaceId(), row.getConnectionId());
            if (usable.computeIfAbsent(scope.connectionId(), _ -> usable(scope)))
                scopes.computeIfAbsent(row.getNativeId(), _ -> new ArrayList<>())
                        .add(scope);
        }
        return scopes;
    }

    private boolean usable(Scope scope) {
        return connections
                .findForRequests(scope.workspaceId(), scope.connectionId())
                .filter(ConnectedProjectScopes::answers)
                .isPresent();
    }

    private static boolean answers(ActiveConnection connection) {
        return !connection.has(ConnectionProblemType.PROVIDER_SUSPENDED)
                && !connection.has(ConnectionProblemType.CREDENTIAL_REFUSED);
    }
}
