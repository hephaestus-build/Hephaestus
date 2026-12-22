package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackBots;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackBots.SlackBotCredential;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackCredentialProvider implements ApiCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(SlackCredentialProvider.class);

    private final ConnectionService connectionService;
    private final CredentialReader credentialReader;
    private final SlackBots bots;

    public SlackCredentialProvider(
            ConnectionService connectionService, CredentialReader credentialReader, SlackBots bots) {
        this.connectionService = connectionService;
        this.credentialReader = credentialReader;
        this.bots = bots;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Optional<CredentialBundle> resolve(WorkspaceConnectionRef ref) {
        return credentials(connectionService.findReferenced(ref), ref.workspaceId());
    }

    /** The bot token of the workspace's Slack connection that is active now. */
    public Optional<BearerToken> resolveActive(long workspaceId) {
        return credentials(connectionService.findActive(workspaceId, IntegrationKind.SLACK), workspaceId)
                .filter(BearerToken.class::isInstance)
                .map(BearerToken.class::cast);
    }

    private Optional<CredentialBundle> credentials(Optional<Connection> connection, long workspaceId) {
        if (connection.isEmpty()) {
            log.debug("Slack credential resolve: no Connection for workspace={}", workspaceId);
            return Optional.empty();
        }
        Connection conn = connection.get();
        if (conn.getCredentialsEncrypted() == null) {
            log.warn("Slack Connection {} has no credentials blob — cannot resolve bot token", conn.getId());
            return Optional.empty();
        }
        return credentialReader.credentialsOf(conn);
    }

    public Optional<SlackBotCredential> resolveActiveBinding(long workspaceId, long connectionId, String teamId) {
        return bots.find(workspaceId, connectionId, teamId);
    }

    public Optional<SlackBotCredential> resolveRestoreTeam(long workspaceId, String teamId) {
        return bots.findForRestore(workspaceId, teamId);
    }

    /** Resolve the active installation and its reply eligibility in one snapshot before any Slack call. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<BearerToken> resolveActiveTeam(long workspaceId, String teamId, BooleanSupplier eligible) {
        if (!eligible.getAsBoolean()) return Optional.empty();
        return credentialReader.findActiveBearerToken(workspaceId, IntegrationKind.SLACK, teamId);
    }
}
