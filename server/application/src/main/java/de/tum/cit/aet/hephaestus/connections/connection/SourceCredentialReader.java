package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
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
    private final ConnectionRepository repository;
    private final CredentialReader credentials;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public Optional<SourceAccess> withToken(long workspaceId) {
        return access(workspaceId, credentials::credentialsOf);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SourceAccess> withReadOnlyToken(long workspaceId) {
        return access(workspaceId, credentials::readWithoutRecording);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrent(long workspaceId, ConnectionGrant grant) {
        return activeForRequests(workspaceId)
                .filter(connection -> connection.grant().equals(grant))
                .isPresent();
    }

    private Optional<SourceAccess> access(
            long workspaceId, Function<Connection, Optional<CredentialBundle>> readCredential) {
        return activeForRequests(workspaceId)
                .flatMap(connection -> SourceConnectionReader.toSource(connection)
                        .map(source -> new SourceAccess(
                                source,
                                source.authMode() == AuthMode.PERSONAL_ACCESS_TOKEN
                                        ? readCredential
                                                .apply(connection)
                                                .flatMap(stored -> stored instanceof BearerToken bearer
                                                        ? Optional.of(bearer)
                                                        : Optional.empty())
                                                .orElse(null)
                                        : null)));
    }

    /** Reads the connection, then the workspace, so a workspace that stops between the two reads is refused. */
    private Optional<Connection> activeForRequests(long workspaceId) {
        return SourceConnectionReader.onlyActive(repository.findByWorkspaceIdAndStateAndKindIn(
                        workspaceId, IntegrationState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .filter(connection -> workspaces
                        .findState(workspaceId)
                        .filter(WorkspaceState::active)
                        .isPresent());
    }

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
