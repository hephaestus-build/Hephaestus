package de.tum.cit.aet.hephaestus.connections.api;

import org.jspecify.annotations.Nullable;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectWorkspace {
    /**
     * Connects a new workspace. It must not have a GitHub token connection yet.
     *
     * @param serverUrl the GitHub server, or null for github.com
     */
    void withGitHubToken(
            long workspaceId, String accountLogin, @Nullable String serverUrl, String token, String correlationId);

    /** Connects a new workspace. It must not have a connection to that GitLab server yet. */
    void withGitLabToken(
            long workspaceId, String groupPath, String serverUrl, long groupId, String token, String correlationId);
}
