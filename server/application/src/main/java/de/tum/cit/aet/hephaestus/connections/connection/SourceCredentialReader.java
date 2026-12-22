package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class SourceCredentialReader implements SourceCredentials {
    private static final Logger log = LoggerFactory.getLogger(SourceCredentialReader.class);
    private final ConnectionService connections;
    private final CredentialReader credentials;

    @Override
    public Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind) {
        return connections.findActiveBearerToken(workspaceId, kind);
    }

    @Override
    public Optional<CredentialBundle> gitHubCredential(long workspaceId, long appId) {
        // Only the row lookup joins a transaction. Decryption failures must not mark the caller for rollback.
        var connection =
                connections.findActive(workspaceId, IntegrationKind.GITHUB).orElse(null);
        if (connection == null || connection.getState() != IntegrationState.ACTIVE) return Optional.empty();
        if (connection.getConfig() instanceof ConnectionConfig.GitHubAppConfig app) {
            Long installationId = app.installationId();
            if (installationId == null) {
                log.warn("Active GitHub App connection {} has no installation ID", connection.getInstanceKey());
                return Optional.empty();
            }
            return Optional.of(new InstallationCredential(installationId, String.valueOf(appId)));
        }
        if (!(connection.getConfig() instanceof ConnectionConfig.GitHubPatConfig)) return Optional.empty();
        if (connection.getCredentialsEncrypted() == null) {
            log.warn("GitHub PAT connection {} has no stored credential", connection.getInstanceKey());
            return Optional.empty();
        }
        return credentials.credentialsOf(connection);
    }

    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public Optional<BearerConnection> findActiveBearerConnection(
            long workspaceId, IntegrationKind kind, Function<String, @Nullable String> destination) {
        return connections.findActive(workspaceId, kind).flatMap(connection -> {
            String server = switch (connection.getConfig()) {
                case ConnectionConfig.GitHubPatConfig pat ->
                    pat.sourceOrigin(kind).orElse(null);
                case ConnectionConfig.GitLabConfig gitLab -> gitLab.serverUrl();
                default -> null;
            };
            if (server == null) return Optional.empty();
            String serverUrl = destination.apply(server);
            if (serverUrl == null) return Optional.empty();
            return credentials
                    .credentialsOf(connection)
                    .filter(BearerToken.class::isInstance)
                    .map(BearerToken.class::cast)
                    .map(bearer -> new BearerConnection(serverUrl, bearer));
        });
    }
}
