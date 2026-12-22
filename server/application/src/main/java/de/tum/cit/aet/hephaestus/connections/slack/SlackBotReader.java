package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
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
    public Optional<BoundBot> find(long workspaceId, long connectionId, String teamId) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getKind() == IntegrationKind.SLACK)
                .flatMap(connection -> bot(connection, teamId, credentials::credentialsOf));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BoundBot> findForRestore(long workspaceId, String teamId) {
        return connections
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, IntegrationKind.SLACK, teamId)
                .flatMap(connection -> bot(connection, teamId, credentials::readWithoutRecording));
    }

    private static Optional<BoundBot> bot(
            Connection connection, String teamId, Function<Connection, Optional<CredentialBundle>> read) {
        if (connection.getState() != IntegrationState.ACTIVE
                || !teamId.equals(connection.getInstanceKey())
                || !(connection.getConfig() instanceof SlackConfig config)
                || !teamId.equals(config.teamId())) {
            return Optional.empty();
        }
        String botUserId = config.botUserId();
        if (botUserId == null) return Optional.empty();
        return read.apply(connection)
                .flatMap(bundle -> bundle instanceof BearerToken token
                        ? Optional.of(new BoundBot(botUserId, token))
                        : Optional.empty());
    }
}
