package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Finds the active Slack connection that a caller names, and the token that it stores now. */
@Service
@RequiredArgsConstructor
public class SlackGrants implements MessageRequests {
    private final StoredConnectionQuery connections;
    private final StoredCredentials credentials;

    @Override
    @Transactional(readOnly = true)
    public Optional<MessageGrant> find(long workspaceId, ConnectionPurpose purpose) {
        return activeGrant(workspaceId, purpose);
    }

    /** One snapshot holds both answers, so a reply never goes to a team that the eligible person did not write in. */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<MessageGrant> find(
            long workspaceId, String teamId, ConnectionPurpose purpose, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return activeGrant(workspaceId, purpose).filter(grant -> grant.teamId().equals(teamId));
    }

    private Optional<MessageGrant> activeGrant(long workspaceId, ConnectionPurpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> grantOf(connection, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MessageGrant> findWithBot(
            long workspaceId, long connectionId, String teamId, ConnectionPurpose purpose) {
        return connections
                .findActive(ref(workspaceId, connectionId, teamId))
                .flatMap(connection -> withBot(connection, teamId, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MessageGrant> findWithBot(long workspaceId, String teamId, ConnectionPurpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> withBot(connection, teamId, purpose));
    }

    /** @throws ConnectionEndedException when the connection is no longer the one of the grant, or its workspace stopped */
    public BearerToken token(MessageGrant grant) {
        var stored = credentials.follow(
                grant.workspaceId(),
                IntegrationKind.SLACK,
                grant.connectionId(),
                grant.lifecycleGeneration(),
                grant.purpose());
        return Objects.requireNonNull(stored.bearer(), "A grant names a connection that stores a token");
    }

    private static WorkspaceConnectionRef ref(long workspaceId, long connectionId, String teamId) {
        return new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, teamId, connectionId);
    }

    private Optional<MessageGrant> withBot(StoredConnection connection, String teamId, ConnectionPurpose purpose) {
        return grantOf(connection, purpose)
                .filter(grant -> grant.botUserId() != null && grant.teamId().equals(teamId));
    }

    private Optional<MessageGrant> grantOf(StoredConnection connection, ConnectionPurpose purpose) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String teamId = config.teamId();
        if (teamId == null || !connection.hasCredentials()) return Optional.empty();
        if (!credentials.admits(connection, purpose)) return Optional.empty();
        return Optional.of(new MessageGrant(
                connection.workspaceId(),
                connection.id(),
                teamId,
                connection.fencingToken().lifecycleGeneration(),
                purpose,
                config.botUserId()));
    }
}
