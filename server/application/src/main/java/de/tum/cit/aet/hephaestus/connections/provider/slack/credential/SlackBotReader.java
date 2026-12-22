package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackBots;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class SlackBotReader implements SlackBots {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<SlackBotCredential> find(long workspaceId, long connectionId, String teamId) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getKind() == IntegrationKind.SLACK)
                .flatMap(connection -> bot(connection, teamId, credentials::credentialsOf));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SlackBotCredential> findForRestore(long workspaceId, String teamId) {
        return connections
                .findByProviderAccount(workspaceId, IntegrationKind.SLACK, teamId)
                .flatMap(connection -> bot(connection, teamId, credentials::readWithoutRecording));
    }

    private static Optional<SlackBotCredential> bot(
            Connection connection, String teamId, Function<Connection, Optional<CredentialBundle>> read) {
        if (connection.getState() != ConnectionState.ACTIVE
                || !teamId.equals(connection.getProviderAccountId())
                || !(connection.getConfig() instanceof SlackConfig config)
                || !teamId.equals(config.teamId())) {
            return Optional.empty();
        }
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return read.apply(connection)
                .flatMap(bundle -> bundle instanceof BearerToken token
                        ? Optional.of(new SlackBotCredential(botUserId, token))
                        : Optional.empty());
    }
}
