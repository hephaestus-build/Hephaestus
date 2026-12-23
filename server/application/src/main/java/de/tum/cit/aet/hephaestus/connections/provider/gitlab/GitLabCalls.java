package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * GitLab's REST API. The caller names whose access it uses and never gets the token.
 *
 * <p>A read repeats after an outage and waits for no limit: it ends with {@link ProviderReply.ThrottleException}, and
 * the job waits. Every other refusal ends it with a {@code WebClientResponseException}. A write ends in the same two
 * ways, but leaves at most once.
 */
public interface GitLabCalls {
    /**
     * The access of the workspace's active connection. A renewed token goes on with it. After a disconnect or a
     * reconnect each call ends with {@link ConnectionEndedException} and sends nothing, so take it once for calls that
     * belong together.
     *
     * @throws IllegalStateException if the workspace has no active GitLab connection or no stored token
     */
    Access ofWorkspace(long workspaceId);

    /**
     * A token that the caller holds, also one that GitLab has not seen yet. If GitLab refuses it, no connection hears of it.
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

        /**
         * Ends with {@link ProviderReply.ThrottleException} while a call to this address must wait. It sends nothing. Ask
         * before the first of several writes that belong together, so that they wait together.
         *
         * @param uri as for {@link #read}
         */
        void checkLimit(HttpMethod method, String uri);

        /**
         * Sends a write once. After an outage it may have arrived, so only its writer can read GitLab and decide.
         *
         * @param longest for the answer, once the request leaves
         * @param guard asked with {@code operation} as the last step before the request leaves. What it throws comes
         *     out as it is
         * @param uri as for {@link #read}
         */
        <T> ResponseEntity<T> send(
                Duration longest,
                ProviderWriteGuard guard,
                String operation,
                HttpMethod method,
                @Nullable Object payload,
                Class<T> body,
                String uri,
                Object... variables);
    }
}
