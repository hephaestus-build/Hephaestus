package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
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

    @Override
    public List<IntegrationRef> findActiveRefs(long workspaceId) {
        return connections.findActiveRefs(workspaceId, IntegrationKind.SLACK);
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

    /**
     * Read active and suspended owners in one snapshot, active first. A suspension must not hide an uninstall.
     * Two owners of the same rank do not identify a workspace.
     */
    private Optional<Long> findOwningWorkspaceId(String teamId, boolean includeSuspended) {
        if (teamId.isBlank()) return Optional.empty();
        var live = connections.findLiveOwners(IntegrationKind.SLACK, teamId, Limit.of(3));
        var active = live.stream()
                .filter(owner -> owner.state() == IntegrationState.ACTIVE)
                .toList();
        if (active.size() > 1) return Optional.empty();
        if (active.size() == 1) return Optional.of(active.getFirst().workspaceId());
        if (!includeSuspended || live.size() != 1) return Optional.empty();
        return Optional.of(live.getFirst().workspaceId());
    }

    @Override
    public Optional<Long> resolveWorkspaceId(String teamId) {
        return findOwningWorkspaceId(teamId, false);
    }

    @Override
    public Optional<Long> resolveChannelWorkspaceId(String teamId) {
        return resolveWorkspaceId(teamId)
                .filter(workspaceId ->
                        findActiveTeamId(workspaceId).filter(teamId::equals).isPresent());
    }

    @Override
    public Optional<Long> resolveWorkspaceIdForUninstall(String teamId) {
        return findOwningWorkspaceId(teamId, true);
    }

    @Override
    @Transactional
    public <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work) {
        return activeConnections.whileActive(workspaceId, IntegrationKind.SLACK, teamId, work);
    }
}
