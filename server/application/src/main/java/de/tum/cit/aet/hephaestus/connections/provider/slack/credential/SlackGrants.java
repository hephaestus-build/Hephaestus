package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackAccess;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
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
public class SlackGrants implements SlackAccess {
    private final StoredConnectionQuery connections;
    private final StoredCredentials credentials;

    @Override
    @Transactional(readOnly = true)
    public Optional<Grant> find(long workspaceId, ConnectionPurpose purpose) {
        return activeGrant(workspaceId, purpose);
    }

    /** One snapshot holds both answers, so a reply never goes to a team that the eligible person did not write in. */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Grant> find(long workspaceId, String teamId, ConnectionPurpose purpose, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return activeGrant(workspaceId, purpose).filter(grant -> grant.teamId().equals(teamId));
    }

    private Optional<Grant> activeGrant(long workspaceId, ConnectionPurpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> grantOf(connection, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, long connectionId, String teamId, ConnectionPurpose purpose) {
        return connections
                .findActive(ref(workspaceId, connectionId, teamId))
                .flatMap(connection -> botOf(connection, teamId, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, String teamId, ConnectionPurpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> botOf(connection, teamId, purpose));
    }

    /** @throws ConnectionEndedException when the connection is no longer the one of the grant, or its workspace stopped */
    public BearerToken token(Grant grant) {
        var stored = credentials.follow(
                grant.workspaceId(),
                IntegrationKind.SLACK,
                grant.connectionId(),
                grant.lifecycleGeneration(),
                grant.purpose());
        return Objects.requireNonNull(stored.token(), "A grant names a connection that stores a token");
    }

    private static WorkspaceConnectionRef ref(long workspaceId, long connectionId, String teamId) {
        return new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, teamId, connectionId);
    }

    private Optional<Bot> botOf(StoredConnection connection, String teamId, ConnectionPurpose purpose) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return grantOf(connection, purpose)
                .filter(grant -> grant.teamId().equals(teamId))
                .map(grant -> new Bot(grant, botUserId));
    }

    private Optional<Grant> grantOf(StoredConnection connection, ConnectionPurpose purpose) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String teamId = config.teamId();
        if (teamId == null || !connection.hasCredentials()) return Optional.empty();
        if (!credentials.admits(connection, purpose)) return Optional.empty();
        return Optional.of(new Grant(
                connection.workspaceId(),
                connection.id(),
                teamId,
                connection.fencingToken().lifecycleGeneration(),
                purpose));
    }
}
