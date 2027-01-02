package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import org.jspecify.annotations.Nullable;

/**
 * The server and the credential of one attempt, from one read of the connection, so a token goes only to the server that
 * it was stored with.
 *
 * @param holder the connection that stores the token, or null if none does
 */
record GitLabCredential(
        String serverUrl, @Nullable String token, @Nullable Holder holder) {
    record Holder(long workspaceId, ConnectionFencingToken fencingToken) {}

    /** Excludes the token, so that no log can show it. */
    @Override
    public String toString() {
        return "GitLabCredential[serverUrl=" + serverUrl + ", holder=" + holder + "]";
    }
}
