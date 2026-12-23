package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import java.time.Duration;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;

/**
 * GitLab's REST API. The caller names whose access it uses and never gets the token.
 *
 * <p>A read repeats after an outage and waits for no limit: it ends with {@link ProviderReply.ThrottleException}, and
 * the job waits. Every other refusal ends it with a {@code WebClientResponseException}.
 */
public interface GitLabCalls {
    /**
     * The access of the workspace's active connection. A renewed token goes on with it. After a disconnect or a
     * reconnect each read ends with {@link ConnectionEndedException} and sends nothing, so take it once for reads that
     * belong together.
     *
     * @throws IllegalStateException if the workspace has no active GitLab connection or no stored token
     */
    Access ofWorkspace(long workspaceId);

    /**
     * A token that is no stored credential of a connection. If GitLab refuses it, no connection hears of it.
     *
     * @throws IllegalArgumentException if the server may not be asked
     */
    Access ofToken(String serverUrl, String token);

    /** What the server at {@code serverUrl} shows to everyone. */
    Access withoutToken(String serverUrl);

    interface Access {
        /**
         * @param longest for all attempts together
         * @param uri a path below {@code /api/v4}. Give an ID as a variable: GitLab can limit one address, and the calls to
         *     it share the wait
         */
        default <T> ResponseEntity<T> read(Duration longest, Class<T> body, String uri, Object... variables) {
            return read(longest, ParameterizedTypeReference.forType(body), uri, variables);
        }

        <T> ResponseEntity<T> read(
                Duration longest, ParameterizedTypeReference<T> body, String uri, Object... variables);
    }
}
