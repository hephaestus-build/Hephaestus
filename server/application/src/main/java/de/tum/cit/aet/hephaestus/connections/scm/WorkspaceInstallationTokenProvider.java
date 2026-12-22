package de.tum.cit.aet.hephaestus.connections.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import org.springframework.stereotype.Component;

/**
 * Answers for a workspace from one read of its lifecycle status and one of its active SCM connection, and for an
 * installation from the GitHub App, the only App of a source-control provider.
 */
@Component
public class WorkspaceInstallationTokenProvider implements InstallationTokenProvider {

    private final ActiveWorkspaceIds workspaces;
    private final ActiveScmConnections activeScm;
    private final GitHubAppTokenService app;

    public WorkspaceInstallationTokenProvider(
            ActiveWorkspaceIds workspaces, ActiveScmConnections activeScm, GitHubAppTokenService app) {
        this.workspaces = workspaces;
        this.activeScm = activeScm;
        this.app = app;
    }

    @Override
    public ScmConnection connection(Long scopeId, IntegrationKind kind) {
        return activeScm
                .settings(scopeId, kind)
                .map(WorkspaceInstallationTokenProvider::normalize)
                .orElse(ScmConnection.NONE);
    }

    @Override
    public ScmAccess access(Long scopeId, IntegrationKind kind) {
        return activeScm
                .withToken(scopeId)
                .filter(scm -> scm.kind() == kind)
                .map(scm -> new ScmAccess(
                        true,
                        normalize(scm.connection()),
                        scm.bearer() == null ? null : scm.bearer().token()))
                // Only an active scope may call the provider, so an inactive one gets no connection either.
                .orElseGet(() -> new ScmAccess(workspaces.isActive(scopeId), ScmConnection.NONE, null));
    }

    @Override
    public boolean isAppConfigured() {
        return app.isConfigured();
    }

    @Override
    public long appId() {
        return app.getConfiguredAppId();
    }

    @Override
    public String installationToken(long installationId) {
        return app.getInstallationToken(installationId);
    }

    private static ScmConnection normalize(ScmConnection connection) {
        return connection.serverUrl() != null && connection.serverUrl().isBlank()
                ? new ScmConnection(connection.authMode(), connection.installationId(), null)
                : connection;
    }
}
