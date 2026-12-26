package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.AccountWorkspace;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Retention and pending actions still need the stored bindings when the operator disables Slack. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Transactional(readOnly = true)
class SlackConnectionResolver implements MessageTeams, MessageHistory {

    private final StoredConnectionQuery stored;

    @Override
    public boolean refusesToken(long workspaceId) {
        return stored.findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK)
                .isPresent();
    }

    @Override
    public Optional<MessageTeam> findActive(long workspaceId) {
        return stored.findActive(workspaceId, IntegrationKind.SLACK).flatMap(SlackConnectionResolver::teamOf);
    }

    private static Optional<MessageTeam> teamOf(StoredConnection connection) {
        return settings(connection)
                .flatMap(config -> Optional.ofNullable(config.teamId())
                        .map(teamId -> new MessageTeam(teamId, config.botUserId(), connection.fencingToken())));
    }

    @Override
    public Optional<Long> findWorkspaceId(String teamId) {
        if (teamId.isBlank()) return Optional.empty();
        return stored.findActiveWorkspaceId(IntegrationKind.SLACK, teamId);
    }

    @Override
    public Optional<String> findStoredTeamId(long workspaceId) {
        return storedConfig(workspaceId).map(SlackConfig::teamId);
    }

    @Override
    public Optional<Long> findStoredWorkspaceId(String teamId) {
        if (teamId.isBlank()) return Optional.empty();
        return stored.findActiveWorkspaceId(IntegrationKind.SLACK, teamId)
                .or(() -> stored.findWorkspaceIdAwaitingErasure(IntegrationKind.SLACK, teamId));
    }

    @Override
    public Map<String, List<Long>> findWorkspaceIdsByTeam(Collection<String> teamIds) {
        if (teamIds.isEmpty()) return Map.of();
        return stored.findWorkspacesOfAccounts(IntegrationKind.SLACK, teamIds).stream()
                .collect(Collectors.groupingBy(
                        AccountWorkspace::providerAccountId,
                        Collectors.mapping(AccountWorkspace::workspaceId, Collectors.toList())));
    }

    @Override
    public int retentionDays(long workspaceId) {
        return storedConfig(workspaceId)
                .map(SlackConfig::retentionDaysOrDefault)
                .orElse(SlackConfig.DEFAULT_RETENTION_DAYS);
    }

    private Optional<SlackConfig> storedConfig(long workspaceId) {
        return stored.findStored(workspaceId, IntegrationKind.SLACK).flatMap(SlackConnectionResolver::settings);
    }

    private static Optional<SlackConfig> settings(StoredConnection connection) {
        return connection.config() instanceof SlackConfig config ? Optional.of(config) : Optional.empty();
    }
}
