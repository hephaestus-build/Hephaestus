package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The credential of one attempt.
 *
 * @param limit the name under which GitHub counts it
 * @param installationId set for a token that this server can mint again
 * @param observation the connection and credential that the attempt can report a refusal for
 */
record GitHubCredential(
        String token,
        String limit,
        @Nullable Long installationId,
        @Nullable Observation observation) {
    record Observation(long workspaceId, ConnectionFencingToken fence, Instant askedAt) {}

    /** Without the token, because this text can reach a log line. */
    @Override
    public String toString() {
        return "GitHubCredential[token=***, limit=" + limit + "]";
    }
}
