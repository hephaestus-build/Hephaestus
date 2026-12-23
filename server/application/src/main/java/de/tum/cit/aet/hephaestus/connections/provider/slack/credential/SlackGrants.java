package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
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
    private final ConnectionService connections;
    private final CredentialReader credentials;

    @Override
    @Transactional(readOnly = true)
    public Optional<Grant> find(long workspaceId) {
        return connections.findActive(workspaceId, IntegrationKind.SLACK).flatMap(SlackGrants::grantOf);
    }

    /** One snapshot holds both answers, so a reply never goes to a team that the eligible person did not write in. */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Grant> find(long workspaceId, String teamId, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return connections
                .findByProviderAccountId(workspaceId, IntegrationKind.SLACK, teamId)
                .flatMap(SlackGrants::grantOf);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, long connectionId, String teamId) {
        return connections.findInWorkspace(workspaceId, connectionId).flatMap(connection -> botOf(connection, teamId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, String teamId) {
        return connections
                .findByProviderAccountId(workspaceId, IntegrationKind.SLACK, teamId)
                .flatMap(connection -> botOf(connection, teamId));
    }

    /** Empty when the connection ended, was made again, or stores no token. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> token(Grant grant) {
        return token(grant, credentials::credentialsOf);
    }

    /** The same token, without a record of whether it could be read. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> tokenForRestore(Grant grant) {
        return token(grant, credentials::readWithoutRecording);
    }

    private Optional<BearerToken> token(Grant grant, Function<Connection, Optional<CredentialBundle>> read) {
        return connections
                .findInWorkspace(grant.workspaceId(), grant.connectionId())
                .filter(connection -> grantOf(connection).filter(grant::equals).isPresent())
                .flatMap(read)
                .filter(BearerToken.class::isInstance)
                .map(BearerToken.class::cast);
    }

    private static Optional<Bot> botOf(Connection connection, String teamId) {
        if (!(connection.getConfig() instanceof SlackConfig config)) return Optional.empty();
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return grantOf(connection)
                .filter(grant -> grant.teamId().equals(teamId))
                .map(grant -> new Bot(grant, botUserId));
    }

    private static Optional<Grant> grantOf(Connection connection) {
        if (connection.getState() != ConnectionState.ACTIVE || !(connection.getConfig() instanceof SlackConfig config))
            return Optional.empty();
        String teamId = config.teamId();
        if (teamId == null) return Optional.empty();
        return Optional.of(new Grant(
                connection.getWorkspaceId(), connection.getId(), teamId, connection.getLifecycleGeneration()));
    }
}
