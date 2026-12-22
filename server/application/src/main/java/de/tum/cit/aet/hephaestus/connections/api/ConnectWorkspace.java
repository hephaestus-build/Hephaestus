package de.tum.cit.aet.hephaestus.connections.api;

import org.jspecify.annotations.Nullable;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectWorkspace {
    /**
     * Connects the workspace to {@code installationId} of the GitHub App and ends any other GitHub connection of it.
     * An active connection to the installation stays as it is.
     *
     * @throws IllegalStateException if an admin disconnected the installation, or ended it after it was read
     * @throws org.springframework.web.server.ResponseStatusException if the removal of the installation at GitHub is
     *     still unresolved
     */
    void toInstallation(
            long workspaceId, long appId, long installationId, @Nullable String accountLogin, String correlationId);

    /** @param serverUrl the GitHub server, or null for github.com */
    void withGitHubToken(
            long workspaceId, String accountLogin, @Nullable String serverUrl, String token, String correlationId);

    void withGitLabToken(
            long workspaceId, String groupPath, String serverUrl, long groupId, String token, String correlationId);

    /** Whether the workspace reads GitHub with a stored token. An installation does not replace that. */
    boolean usesGitHubToken(long workspaceId);
}
