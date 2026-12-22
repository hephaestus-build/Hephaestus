package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.spi.AuthMode;
import de.tum.cit.aet.hephaestus.connections.spi.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A workspace's one active GitHub or GitLab connection, read in one query. Hephaestus supports one SCM provider per
 * workspace, so two active SCM rows are corrupt data and every read fails loud.
 */
@Component
public class ActiveScmConnections implements ActiveScmCredentials {

    static final List<IntegrationKind> SCM_KINDS = List.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB);

    private final ConnectionRepository connections;
    private final CredentialReader credentials;

    public ActiveScmConnections(ConnectionRepository connections, CredentialReader credentials) {
        this.connections = connections;
        this.credentials = credentials;
    }

    @Transactional(readOnly = true)
    public Optional<IntegrationKind> kind(long workspaceId) {
        return active(workspaceId).map(Connection::getKind);
    }

    /** The configuration of the active connection to {@code kind}, without its credential. */
    @Transactional(readOnly = true)
    public Optional<ScmConnection> settings(long workspaceId, IntegrationKind kind) {
        return active(workspaceId)
                .filter(connection -> connection.getKind() == kind)
                .map(connection -> settings(connection.getConfig()));
    }

    private static ScmConnection settings(ConnectionConfig config) {
        return switch (config) {
            case ConnectionConfig.GitHubAppConfig app ->
                new ScmConnection(AuthMode.INSTALLATION_APP, app.installationId(), app.serverUrl());
            case ConnectionConfig.GitHubPatConfig pat ->
                new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, pat.serverUrl());
            case ConnectionConfig.GitLabConfig gitlab ->
                new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, gitlab.serverUrl());
            default -> ScmConnection.NONE;
        };
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrent(long workspaceId, ActiveScm credential) {
        return activeForRequests(workspaceId)
                .filter(connection -> connection.getId() == credential.connectionId()
                        && connection.getCredentialsGeneration() == credential.credentialsGeneration())
                .isPresent();
    }

    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public Optional<ActiveScm> withToken(long workspaceId) {
        return withToken(workspaceId, credentials::credentialsOf);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ActiveScm> withReadOnlyToken(long workspaceId) {
        return withToken(workspaceId, credentials::readWithoutRecording);
    }

    private Optional<ActiveScm> withToken(
            long workspaceId, Function<Connection, Optional<CredentialBundle>> readCredential) {
        return activeForRequests(workspaceId).map(connection -> {
            connection.assertKindMatchesConfigSubtype();
            var settings = settings(connection.getConfig());
            BearerToken bearer = settings.authMode() == AuthMode.PERSONAL_ACCESS_TOKEN
                    ? readCredential
                            .apply(connection)
                            .flatMap(b -> b instanceof BearerToken read ? Optional.of(read) : Optional.empty())
                            .orElse(null)
                    : null;
            return new ActiveScm(
                    connection.getId(), connection.getCredentialsGeneration(), connection.getKind(), settings, bearer);
        });
    }

    private Optional<Connection> activeForRequests(long workspaceId) {
        return oneActive(connections.findActiveForRequests(workspaceId, SCM_KINDS));
    }

    private Optional<Connection> active(long workspaceId) {
        return oneActive(
                connections.findByWorkspaceIdAndStateAndKindIn(workspaceId, IntegrationState.ACTIVE, SCM_KINDS));
    }

    private static Optional<Connection> oneActive(List<Connection> active) {
        if (active.size() > 1) {
            throw new IllegalStateException(
                    "This workspace has active GitHub and GitLab connections, which Hephaestus does not support. Ask your instance operator to fix it.");
        }
        return active.stream().findFirst();
    }
}
