package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import org.jspecify.annotations.Nullable;

/**
 * The credential of one attempt.
 *
 * @param limit the name under which GitHub counts it
 * @param installationId set for a token that this server can mint again
 * @param workspaceId set for the stored token of a connection
 */
record GitHubCredential(
        String token,
        String limit,
        @Nullable Long installationId,
        @Nullable Long workspaceId) {
    /** Without the token, because this text can reach a log line. */
    @Override
    public String toString() {
        return "GitHubCredential[token=***, limit=" + limit + "]";
    }
}
