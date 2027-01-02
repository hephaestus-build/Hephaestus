package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.AccountWorkspace;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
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
    private final StoredCredentials credentials;

    @Override
    public MessageUse findUse(long workspaceId) {
        if (paused(workspaceId) || refusedSince(workspaceId).isPresent()) return new MessageUse(null, true);
        return new MessageUse(
                stored.findActive(workspaceId, IntegrationKind.SLACK)
                        .filter(connection -> credentials.admits(connection, ConnectionPurpose.WORK))
                        .flatMap(SlackConnectionResolver::teamOf)
                        .orElse(null),
                false);
    }

    @Override
    public MessageUse findUse(long workspaceId, long connectionId) {
        var ref = new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, null, connectionId);
        if (stored.findActive(ref).filter(StoredConnection::paused).isPresent() || stored.credentialRefused(ref))
            return new MessageUse(null, true);
        return new MessageUse(
                stored.findActive(ref)
                        .filter(connection -> credentials.admits(connection, ConnectionPurpose.WORK))
                        .flatMap(SlackConnectionResolver::teamOf)
                        .orElse(null),
                false);
    }

    @Override
    public boolean paused(long workspaceId) {
        return stored.findActive(workspaceId, IntegrationKind.SLACK)
                .filter(StoredConnection::paused)
                .isPresent();
    }

    private Optional<Instant> refusedSince(long workspaceId) {
        return stored.findCredentialRefusedSince(workspaceId, IntegrationKind.SLACK);
    }

    @Override
    public Optional<MessageTeam> findActive(long workspaceId) {
        return stored.findActive(workspaceId, IntegrationKind.SLACK).flatMap(SlackConnectionResolver::teamOf);
    }

    private static Optional<MessageTeam> teamOf(StoredConnection connection) {
        return settings(connection)
                .flatMap(config -> Optional.ofNullable(config.teamId())
                        .map(teamId -> new MessageTeam(
                                connection.workspaceId(),
                                teamId,
                                config.botUserId(),
                                connection.fencingToken(),
                                connection.activatedAt(),
                                config.teamUrl())));
    }

    @Override
    public List<StoredTeam> findStored(long workspaceId) {
        return stored.findWithData(workspaceId, IntegrationKind.SLACK).stream()
                .flatMap(connection -> Optional.ofNullable(connection.providerAccountId())
                        .filter(teamId -> !teamId.isBlank())
                        .map(teamId -> new StoredTeam(
                                workspaceId, connection.id(), teamId, connection.displayName(), !connection.active()))
                        .stream())
                .toList();
    }

    @Override
    public List<Long> findStoredWorkspaceIds() {
        return stored.findWorkspaceIdsWithData(IntegrationKind.SLACK);
    }

    @Override
    public Optional<Instant> removedAt(long workspaceId) {
        return refusedSince(workspaceId).or(() -> stored.findRemovedAt(workspaceId, IntegrationKind.SLACK));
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
    public Set<String> findTeamIds(long workspaceId) {
        return stored.findEver(workspaceId, IntegrationKind.SLACK).stream()
                .map(ConnectionView::providerAccountId)
                .filter(Objects::nonNull)
                .filter(teamId -> !teamId.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public OptionalInt retentionDays(long workspaceId) {
        return stored
                .findStored(workspaceId, IntegrationKind.SLACK)
                .flatMap(SlackConnectionResolver::settings)
                .map(SlackConfig::retentionDays)
                .stream()
                .mapToInt(Integer::intValue)
                .findFirst();
    }

    private static Optional<SlackConfig> settings(StoredConnection connection) {
        return connection.config() instanceof SlackConfig config ? Optional.of(config) : Optional.empty();
    }
}
