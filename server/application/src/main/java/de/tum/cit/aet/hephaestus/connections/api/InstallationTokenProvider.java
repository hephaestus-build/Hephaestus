package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/**
 * A workspace's access to its source-control provider, and the access of this server's App to its installations. An
 * event can name an installation without a workspace, so the App is asked by installation, not by workspace.
 */
@SourceControlContract
public interface InstallationTokenProvider {

    /**
     * The settings of the scope's active connection to {@code kind}, from one read. Reads no credential. {@link
     * ScmConnection#NONE} without such a connection, also while the scope is connected to another tool.
     */
    ScmConnection connection(Long scopeId, IntegrationKind kind);

    /**
     * The scope's access to {@code kind}, from one read of the workspace and one of its active connection. The stored
     * token is read only for an active scope. A scope that is connected to another tool has no connection here, so a
     * client never sends one tool the token of another.
     */
    ScmAccess access(Long scopeId, IntegrationKind kind);

    /** Whether this server has an App and the key to sign as it. Without one, the App has no token. */
    boolean isAppConfigured();

    /** The ID of this server's App; 0 without one. */
    long appId();

    /**
     * A valid access token of an installation. It is cached, so ask again for each use.
     *
     * @throws InstallationNotFoundException if the installation is gone
     * @throws InstallationSuspendedException if the provider paused the installation
     */
    String installationToken(long installationId);

    /**
     * @param authMode       how the scope authenticates; {@code INSTALLATION_APP} when it has no SCM connection
     * @param installationId the GitHub App installation, in App mode
     * @param serverUrl      the connection's self-hosted server URL; null for the provider's default
     */
    record ScmConnection(
            AuthMode authMode,
            @Nullable Long installationId,
            @Nullable String serverUrl) {
        public static final ScmConnection NONE = new ScmConnection(AuthMode.INSTALLATION_APP, null, null);
    }

    /**
     * @param active              false for a suspended, purged or unknown scope, which must not call the provider
     * @param personalAccessToken the stored token of a GitHub PAT or GitLab connection of an active scope; never an
     *                            App's stored identity
     */
    record ScmAccess(
            boolean active,
            ScmConnection connection,
            @Nullable String personalAccessToken) {
        /** Keeps the token out of logs and test failure output. */
        @Override
        public String toString() {
            return "ScmAccess[active=" + active + ", connection=" + connection + ", personalAccessToken="
                    + (personalAccessToken == null ? "null" : "***") + "]";
        }
    }
}
