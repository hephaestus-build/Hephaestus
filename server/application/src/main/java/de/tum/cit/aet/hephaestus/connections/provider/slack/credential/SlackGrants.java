package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader.FencedBearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackAccess;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Finds the active Slack connection that a caller names, and the token that it stores now. */
@Service
@RequiredArgsConstructor
public class SlackGrants implements SlackAccess {
    private final StoredConnectionQuery connections;
    private final CredentialReader credentials;

    @Override
    @Transactional(readOnly = true)
    public Optional<Grant> find(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> grantOf(workspaceId, connection));
    }

    /** One snapshot holds both answers, so a reply never goes to a team that the eligible person did not write in. */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Grant> find(long workspaceId, String teamId, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return find(workspaceId).filter(grant -> grant.teamId().equals(teamId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, long connectionId, String teamId) {
        return connections
                .findActive(new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, teamId, connectionId))
                .flatMap(connection -> botOf(workspaceId, connection, teamId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, String teamId) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> botOf(workspaceId, connection, teamId));
    }

    /** Empty when the connection ended, was made again, or stores no token. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> token(Grant grant) {
        return token(grant, credentials::findActiveFencedBearerToken);
    }

    /** The same token, without a record of whether it could be read. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> tokenForRestore(Grant grant) {
        return token(grant, credentials::findActiveFencedBearerTokenWithoutRecording);
    }

    /** A connection of another team, or one that was made again, is not the one that the grant names. */
    private Optional<BearerToken> token(
            Grant grant, Function<WorkspaceConnectionRef, Optional<FencedBearerToken>> read) {
        var ref = new WorkspaceConnectionRef(
                IntegrationKind.SLACK, grant.workspaceId(), grant.teamId(), grant.connectionId());
        return connections
                .findActive(ref)
                .filter(connection -> grantOf(grant.workspaceId(), connection)
                        .filter(grant::equals)
                        .isPresent())
                .flatMap(connection -> read.apply(ref)
                        .filter(token -> token.fencingToken().equals(connection.fencingToken()))
                        .map(FencedBearerToken::bearer));
    }

    private static Optional<Bot> botOf(long workspaceId, StoredConnection connection, String teamId) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return grantOf(workspaceId, connection)
                .filter(grant -> grant.teamId().equals(teamId))
                .map(grant -> new Bot(grant, botUserId));
    }

    private static Optional<Grant> grantOf(long workspaceId, StoredConnection connection) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String teamId = config.teamId();
        if (teamId == null) return Optional.empty();
        return Optional.of(new Grant(
                workspaceId, connection.id(), teamId, connection.fencingToken().lifecycleGeneration()));
    }
}
