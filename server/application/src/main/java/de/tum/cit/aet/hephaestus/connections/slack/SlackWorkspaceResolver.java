package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Retention and pending actions still need the stored bindings when the operator disables Slack. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Transactional(readOnly = true)
class SlackWorkspaceResolver implements SlackBindings {

    private final ConnectionRepository connections;
    private final ConnectionQueries queries;
    private final ActiveConnectionGuard activeConnections;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    public List<IntegrationRef> findActiveRefs(long workspaceId) {
        return workspaces
                .findState(workspaceId)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .map(_ -> connections.findActiveRefs(workspaceId, IntegrationKind.SLACK))
                .orElseGet(List::of);
    }

    @Override
    public Optional<String> findActiveTeamId(long workspaceId) {
        return activeConfig(workspaceId).map(ConnectionConfig.SlackConfig::teamId);
    }

    @Override
    public int retentionDays(long workspaceId) {
        return activeConfig(workspaceId)
                .map(ConnectionConfig.SlackConfig::retentionDaysOrDefault)
                .orElse(ConnectionConfig.SlackConfig.DEFAULT_RETENTION_DAYS);
    }

    private Optional<ConnectionConfig.SlackConfig> activeConfig(long workspaceId) {
        return queries.findActive(workspaceId, IntegrationKind.SLACK)
                .map(ConnectionQueries.ConnectionSnapshot::config)
                .filter(ConnectionConfig.SlackConfig.class::isInstance)
                .map(ConnectionConfig.SlackConfig.class::cast);
    }

    @Override
    public Optional<Long> resolveWorkspaceId(String teamId) {
        return activeConnections.findOwner(IntegrationKind.SLACK, teamId);
    }

    @Override
    public Optional<Long> resolveChannelWorkspaceId(String teamId) {
        return resolveWorkspaceId(teamId)
                .filter(workspaceId ->
                        findActiveTeamId(workspaceId).filter(teamId::equals).isPresent());
    }

    @Override
    @Transactional
    public <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work) {
        return activeConnections.whileActive(workspaceId, IntegrationKind.SLACK, teamId, work);
    }
}
