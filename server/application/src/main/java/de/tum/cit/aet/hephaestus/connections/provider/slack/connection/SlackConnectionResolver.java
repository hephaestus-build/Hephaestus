package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionActivationQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
class SlackConnectionResolver implements SlackStoredConnections {

    private final ConnectionRepository connections;
    private final ConnectionQueries queries;
    private final ActiveConnectionGuard activeConnections;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionActivationQuery metadata;

    @Override
    public List<WorkspaceConnectionRef> findActiveRefs(long workspaceId) {
        return workspaces
                .findState(workspaceId)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .filter(_ -> refusedSince(workspaceId).isEmpty())
                .map(_ -> connections.findActiveRefs(workspaceId, IntegrationKind.SLACK))
                .orElseGet(List::of);
    }

    @Override
    public boolean refusesToken(long workspaceId) {
        return refusedSince(workspaceId).isPresent();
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
        return refusedSince(workspaceId)
                .or(() -> Optional.ofNullable(connections.findRemovedAt(workspaceId, IntegrationKind.SLACK)));
    }

    /** Since when Slack refuses the token of the active connection. An earlier release did not record the time. */
    private Optional<Instant> refusedSince(long workspaceId) {
        return connections.findSummaryRows(workspaceId).stream()
                .filter(row -> row.kind() == IntegrationKind.SLACK)
                .flatMap(row -> row.problems().stream()
                        .filter(problem -> problem.type() == ConnectionProblemType.CREDENTIAL_REFUSED)
                        .map(problem -> Objects.requireNonNullElse(problem.since(), row.updatedAt())))
                .findFirst();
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
        return queries.findActive(workspaceId, IntegrationKind.SLACK)
                .map(ConnectionQueries.ConnectionSnapshot::config)
                .filter(SlackConfig.class::isInstance)
                .map(SlackConfig.class::cast);
    }

    private Optional<SlackConfig> storedConfig(long workspaceId) {
        return activeConfig(workspaceId)
                .or(() -> queries.findAwaitingErasure(workspaceId, IntegrationKind.SLACK).stream()
                        .map(ConnectionQueries.ConnectionView::config)
                        .filter(SlackConfig.class::isInstance)
                        .map(SlackConfig.class::cast)
                        .findFirst());
    }

    @Override
    public Optional<Long> resolveWorkspaceId(String teamId) {
        return activeConnections.findOwner(IntegrationKind.SLACK, teamId);
    }

    @Override
    public Optional<Long> resolveRemovedWorkspaceId(String teamId) {
        if (teamId.isBlank()) return Optional.empty();
        List<Long> owners = connections.findWorkspaceIdsAwaitingErasure(IntegrationKind.SLACK, teamId);
        return owners.size() == 1 ? Optional.of(owners.getFirst()) : Optional.empty();
    }

    @Override
    public List<Long> findRemovedWorkspaceIds() {
        return connections.findWorkspaceIdsAwaitingErasure(IntegrationKind.SLACK);
    }

    @Override
    public Optional<Instant> activeSince(long workspaceId) {
        return queries.findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> metadata.latestActivation(workspaceId, connection.id()));
    }

    @Override
    @Transactional
    public <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work) {
        return activeConnections.whileActive(workspaceId, IntegrationKind.SLACK, teamId, work);
    }

    @Override
    @Transactional
    public <T> Optional<T> whileStored(long workspaceId, String teamId, Supplier<T> work) {
        Optional<Long> connectionId = queries.findActive(workspaceId, IntegrationKind.SLACK)
                .map(ConnectionQueries.ConnectionSnapshot::id)
                .or(() -> queries.findAwaitingErasure(workspaceId, IntegrationKind.SLACK).stream()
                        .filter(view -> teamId.equals(view.providerAccountId()))
                        .map(ConnectionQueries.ConnectionView::id)
                        .findFirst());
        if (connectionId.isEmpty()) return Optional.empty();
        connections.acquireLifecycleLock(connectionId.get(), workspaceId);
        // A removal, a reconnect or the erasure can have committed while this waited. Only the erasure ends the work.
        if (!resolveWorkspaceId(teamId)
                .or(() -> resolveRemovedWorkspaceId(teamId))
                .equals(Optional.of(workspaceId))) return Optional.empty();
        return Optional.ofNullable(work.get());
    }
}
