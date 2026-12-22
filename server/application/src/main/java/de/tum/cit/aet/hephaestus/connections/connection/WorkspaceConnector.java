package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class WorkspaceConnector implements ConnectWorkspace {
    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ProviderResourceRepairs resourceRepairs;
    private final CredentialBundleConverter credentialConverter;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    @Transactional
    public void toInstallation(
            long workspaceId, long appId, long installationId, @Nullable String accountLogin, String correlationId) {
        String instanceKey = Long.toString(installationId);
        // It may retire one connection and then activate this one, which registers its namespace.
        sourceNamespaces.holdBeforeConnection();
        var ref = new IntegrationRef(IntegrationKind.GITHUB, workspaceId, instanceKey);
        resourceRepairs.requireAdoptable(
                ref, new GitHubAppConfig(installationId, appId, accountLogin, null, Set.of()), null);

        // Invariant: one ACTIVE GitHub Connection per workspace.
        for (Connection existing : connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspaceId, IntegrationState.ACTIVE, List.of(ref.kind()))) {
            if (instanceKey.equals(existing.getInstanceKey())) {
                continue;
            }
            connectionLifecycle.transition(
                    existing,
                    new TransitionRequest(
                            IntegrationState.UNINSTALLED,
                            "REPLACED_BY_INSTALL",
                            "SYSTEM",
                            "github-install-" + installationId,
                            correlationId + "-retire-" + existing.getId(),
                            "Replaced by GitHub App installation " + installationId));
        }

        Connection connection = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, ref.kind(), instanceKey)
                .orElseGet(() -> {
                    GitHubAppConfig config = new GitHubAppConfig(installationId, appId, accountLogin, null, Set.of());
                    return create(workspaceId, ref.kind(), instanceKey, config, accountLogin);
                });

        // Refresh accountLogin/orgLogin if renamed since first bind.
        if (accountLogin != null
                && !accountLogin.isBlank()
                && connection.getConfig() instanceof GitHubAppConfig current
                && !accountLogin.equals(current.orgLogin())) {
            connection.setConfig(new GitHubAppConfig(
                    installationId, appId, accountLogin, current.serverUrl(), current.enabledStreams()));
            connection.setDisplayName(accountLogin);
            connection = connectionRepository.save(connection);
        }

        if (connection.getState() != IntegrationState.ACTIVE) {
            connection = connectionLifecycle.transition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE,
                            Connection.AUTOMATIC_BIND,
                            "GITHUB_WEBHOOK",
                            "github-install-" + installationId,
                            correlationId,
                            "Linked workspace to GitHub App installation " + installationId));
            // An admin can end the connection after the caller looked. A bind that the history already holds then
            // changes nothing, so roll back what the caller wrote for it.
            if (connection.getState() != IntegrationState.ACTIVE)
                throw new IllegalStateException("Only a person can connect installation " + installationId + " again");
        }
    }

    @Override
    @Transactional
    public void withGitHubToken(
            long workspaceId, String accountLogin, @Nullable String serverUrl, String token, String correlationId) {
        // Every token connection of GitHub uses the instance key "pat".
        withToken(
                workspaceId,
                IntegrationKind.GITHUB,
                "pat",
                new GitHubPatConfig(accountLogin, serverUrl, Set.of()),
                accountLogin,
                token,
                correlationId);
    }

    @Override
    @Transactional
    public void withGitLabToken(
            long workspaceId, String groupPath, String serverUrl, long groupId, String token, String correlationId) {
        withToken(
                workspaceId,
                IntegrationKind.GITLAB,
                serverUrl,
                new GitLabConfig(serverUrl, groupId, /* gitlabWebhookId */ null, Set.of(), null),
                groupPath,
                token,
                correlationId);
    }

    private void withToken(
            long workspaceId,
            IntegrationKind kind,
            String instanceKey,
            ConnectionConfig config,
            String displayName,
            String token,
            String correlationId) {
        Connection connection = connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, kind, instanceKey)
                .orElseGet(() -> create(workspaceId, kind, instanceKey, config, displayName));
        if (connection.getState() != IntegrationState.ACTIVE) {
            connection = connectionLifecycle.transition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE,
                            "PAT_PROVISIONED",
                            "SYSTEM",
                            "scm-connection-provisioner",
                            correlationId,
                            "Provisioned PAT connection on workspace creation"));
        }
        if (!token.isBlank()) {
            connection.setCredentials(new BearerToken(token, null), credentialConverter);
            connectionRepository.save(connection);
        }
    }

    private Connection create(
            long workspaceId,
            IntegrationKind kind,
            String instanceKey,
            ConnectionConfig config,
            @Nullable String displayName) {
        var workspace = Objects.requireNonNull(entityManager).getReference(Workspace.class, workspaceId);
        Connection fresh = new Connection(workspace, kind, instanceKey, config);
        fresh.setDisplayName(displayName);
        return connectionRepository.save(fresh);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean usesGitHubToken(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(connection -> connection.getConfig() instanceof GitHubPatConfig)
                .filter(Connection::hasCredentials)
                .isPresent();
    }
}
