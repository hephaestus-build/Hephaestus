package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionActivationQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Retention and pending actions still need the stored bindings when the operator disables Slack. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Transactional(readOnly = true)
class SlackConnectionResolver implements SlackStoredConnections {

    private final ConnectionQueries queries;
    private final StoredConnectionQuery stored;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionActivationQuery metadata;

    @Override
    public List<WorkspaceConnectionRef> findActiveRefs(long workspaceId) {
        return workspaces
                .findState(workspaceId)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .filter(_ -> stored.findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK)
                        .isEmpty())
                .flatMap(_ -> queries.findActive(workspaceId, IntegrationKind.SLACK))
                .map(connection -> List.of(new WorkspaceConnectionRef(
                        IntegrationKind.SLACK, workspaceId, connection.providerAccountId(), connection.id())))
                .orElseGet(List::of);
    }

    @Override
    public boolean refusesToken(long workspaceId) {
        return stored.findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK)
                .isPresent();
    }

    @Override
    public Optional<String> findActiveTeamId(long workspaceId) {
        return activeConfig(workspaceId).map(SlackConfig::teamId);
    }

    @Override
    public Optional<String> findStoredTeamId(long workspaceId) {
        return storedConfig(workspaceId).map(SlackConfig::teamId);
    }

    @Override
    public Optional<Instant> removedAt(long workspaceId) {
        return stored.findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK)
                .or(() -> stored.findRemovedAt(workspaceId, IntegrationKind.SLACK));
    }

    @Override
    public int retentionDays(long workspaceId) {
        return storedConfig(workspaceId)
                .map(SlackConfig::retentionDaysOrDefault)
                .orElse(SlackConfig.DEFAULT_RETENTION_DAYS);
    }

    @Override
    public Optional<String> findBotUserId(long workspaceId) {
        return activeConfig(workspaceId).map(SlackConfig::botUserId);
    }

    private Optional<SlackConfig> activeConfig(long workspaceId) {
        return stored.findActive(workspaceId, IntegrationKind.SLACK).flatMap(SlackConnectionResolver::settings);
    }

    private Optional<SlackConfig> storedConfig(long workspaceId) {
        return stored.findStored(workspaceId, IntegrationKind.SLACK).flatMap(SlackConnectionResolver::settings);
    }

    private static Optional<SlackConfig> settings(StoredConnection connection) {
        return connection.config() instanceof SlackConfig config ? Optional.of(config) : Optional.empty();
    }

    @Override
    public Optional<Long> resolveWorkspaceId(String teamId) {
        if (teamId.isBlank()) return Optional.empty();
        return stored.findActiveWorkspaceId(IntegrationKind.SLACK, teamId);
    }

    @Override
    public Optional<Long> resolveRemovedWorkspaceId(String teamId) {
        if (teamId.isBlank()) return Optional.empty();
        return stored.findWorkspaceIdAwaitingErasure(IntegrationKind.SLACK, teamId);
    }

    @Override
    public List<TeamWorkspace> findWorkspacesOfTeams(Collection<String> teamIds) {
        if (teamIds.isEmpty()) return List.of();
        return stored.findWorkspacesOfAccounts(IntegrationKind.SLACK, teamIds).stream()
                .map(row -> new TeamWorkspace(row.workspaceId(), row.providerAccountId()))
                .toList();
    }

    @Override
    public List<Long> findRemovedWorkspaceIds() {
        return stored.findWorkspaceIdsAwaitingErasure(IntegrationKind.SLACK);
    }

    @Override
    public Optional<Instant> activeSince(long workspaceId) {
        return queries.findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> metadata.latestActivation(workspaceId, connection.id()));
    }

    @Override
    public Optional<ConnectionFencingToken> findGrant(long workspaceId, String teamId) {
        return stored.findActive(workspaceId, IntegrationKind.SLACK)
                .filter(connection -> teamId.equals(connection.config().providerAccountId()))
                .map(StoredConnection::fencingToken);
    }
}
