package de.tum.cit.aet.hephaestus.connections.scm.github.app;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Returns the stored PAT or the installation identity used to mint a short-lived token. */
@Component
public class GitHubCredentialProvider implements ApiCredentialProvider {
    private static final Logger log = LoggerFactory.getLogger(GitHubCredentialProvider.class);

    private final ConnectionService connections;
    private final CredentialReader credentials;
    private final GitHubAppTokenService appTokenService;

    public GitHubCredentialProvider(
            ConnectionService connections, CredentialReader credentials, GitHubAppTokenService appTokenService) {
        this.connections = connections;
        this.credentials = credentials;
        this.appTokenService = appTokenService;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<CredentialBundle> resolve(IntegrationRef ref) {
        if (ref == null || ref.kind() != IntegrationKind.GITHUB) {
            return Optional.empty();
        }
        return stored(ref.workspaceId());
    }

    private Optional<CredentialBundle> stored(long workspaceId) {
        // Only the row lookup joins a transaction. Decryption failures must not mark the caller for rollback.
        var connection =
                connections.findActive(workspaceId, IntegrationKind.GITHUB).orElse(null);
        if (connection == null || connection.getState() != IntegrationState.ACTIVE) return Optional.empty();
        if (connection.getConfig() instanceof GitHubAppConfig app) {
            Long installationId = app.installationId();
            if (installationId == null) {
                log.warn("Active GitHub App connection {} has no installation ID", connection.getInstanceKey());
                return Optional.empty();
            }
            return Optional.of(new InstallationCredential(installationId, String.valueOf(appTokenService.appId())));
        }
        if (!(connection.getConfig() instanceof GitHubPatConfig)) return Optional.empty();
        if (connection.getCredentialsEncrypted() == null) {
            log.warn("GitHub PAT connection {} has no stored credential", connection.getInstanceKey());
            return Optional.empty();
        }
        return credentials.credentialsOf(connection);
    }
}
