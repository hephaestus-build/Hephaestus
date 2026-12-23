package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackAccess;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Purpose;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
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
    private final WorkspaceSummaryQuery workspaces;

    @Override
    @Transactional(readOnly = true)
    public Optional<Grant> find(long workspaceId, Purpose purpose) {
        return activeGrant(workspaceId, purpose);
    }

    /** One snapshot holds both answers, so a reply never goes to a team that the eligible person did not write in. */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Grant> find(long workspaceId, String teamId, Purpose purpose, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return activeGrant(workspaceId, purpose).filter(grant -> grant.teamId().equals(teamId));
    }

    private Optional<Grant> activeGrant(long workspaceId, Purpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> grantOf(connection, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, long connectionId, String teamId, Purpose purpose) {
        return connections
                .findActive(ref(workspaceId, connectionId, teamId))
                .flatMap(connection -> botOf(connection, teamId, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bot> findBot(long workspaceId, String teamId, Purpose purpose) {
        return connections
                .findActive(workspaceId, IntegrationKind.SLACK)
                .flatMap(connection -> botOf(connection, teamId, purpose));
    }

    /** Empty when the connection ended, was made again, or stores no token, or when the workspace stopped since. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> token(Grant grant) {
        return token(grant, credentials::findBearerToken);
    }

    /** The same token, without a record of whether it could be read. */
    @Transactional(readOnly = true, noRollbackFor = CredentialUnreadableException.class)
    public Optional<BearerToken> tokenForRestore(Grant grant) {
        return token(grant, credentials::findBearerTokenWithoutRecording);
    }

    /** A connection of another team, or one that was made again, is not the one that the grant names. */
    private Optional<BearerToken> token(Grant grant, Function<StoredConnection, Optional<BearerToken>> read) {
        return connections
                .findActive(ref(grant.workspaceId(), grant.connectionId(), grant.teamId()))
                .filter(connection -> grantOf(connection, grant.purpose())
                        .filter(grant::equals)
                        .isPresent())
                .flatMap(read);
    }

    private static WorkspaceConnectionRef ref(long workspaceId, long connectionId, String teamId) {
        return new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, teamId, connectionId);
    }

    private Optional<Bot> botOf(StoredConnection connection, String teamId, Purpose purpose) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return grantOf(connection, purpose)
                .filter(grant -> grant.teamId().equals(teamId))
                .map(grant -> new Bot(grant, botUserId));
    }

    /** Reads the workspace after the connection, so a workspace that stops between the two reads is refused. */
    private Optional<Grant> grantOf(StoredConnection connection, Purpose purpose) {
        if (!(connection.config() instanceof SlackConfig config)) return Optional.empty();
        String teamId = config.teamId();
        if (teamId == null) return Optional.empty();
        long workspaceId = connection.workspaceId();
        if (purpose == Purpose.WORK
                && workspaces
                        .findState(workspaceId)
                        .filter(WorkspaceState::active)
                        .isEmpty()) return Optional.empty();
        return Optional.of(new Grant(
                workspaceId, connection.id(), teamId, connection.fencingToken().lifecycleGeneration(), purpose));
    }
}
