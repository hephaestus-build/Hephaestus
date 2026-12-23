package de.tum.cit.aet.hephaestus.connections.provider.github;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import java.time.Duration;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * GitHub's REST API. The caller names whose access it uses and never gets the token.
 *
 * <p>A read repeats after an outage and waits for no limit: it ends with {@link ProviderReply.ThrottleException}, and
 * the job waits. Every other refusal ends it with a {@code WebClientResponseException}. A write ends in the same two
 * ways, but leaves at most once.
 */
public interface GitHubCalls {
    /**
     * The access of the workspace's active connection. A renewed token goes on with it. After a disconnect or a
     * reconnect each read ends with {@link ConnectionEndedException} and sends nothing, so take it once for reads that
     * belong together.
     *
     * @throws IllegalStateException if the workspace has no active GitHub connection
     */
    Access ofWorkspace(long workspaceId);

    /** The access of an installation of this server's App, whether or not a workspace is connected to it. */
    Access ofInstallation(long installationId);

    /** A token that is no stored credential of a connection. If GitHub refuses it, no connection hears of it. */
    Access ofToken(String token);

    interface Access {
        /**
         * @param longest for all attempts together
         * @param uri a path below GitHub's API, or a whole link of the same API as GitHub gave it for the next page
         */
        default <T> ResponseEntity<T> read(Duration longest, Class<T> body, String uri, Object... variables) {
            return readAs(GitHubRestApi.JSON, longest, body, uri, variables);
        }

        /** As {@link #read}, for a resource that has more than one form. */
        <T> ResponseEntity<T> readAs(String accept, Duration longest, Class<T> body, String uri, Object... variables);

        /**
         * Sends a write once. After an outage it may have arrived, so only its writer can read GitHub and decide. A
         * redirect ends it as a refusal does: GitHub changed nothing, and only the writer knows whether the new place is
         * right.
         *
         * @param longest for the answer, once the request leaves
         * @param guard asked with {@code operation} as the last step before the request leaves. What it throws comes
         *     out as it is
         */
        <T> ResponseEntity<T> send(
                Duration longest,
                ProviderWriteGuard guard,
                String operation,
                HttpMethod method,
                Object payload,
                Class<T> body,
                String uri,
                Object... variables);
    }
}
