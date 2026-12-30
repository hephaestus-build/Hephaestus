package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * GitLab's API. The caller names whose access it uses and never gets the token.
 *
 * <p>A read repeats after an outage and waits for no limit: it ends with {@link ProviderReply.ThrottleException}, and
 * the job waits. Every other refusal ends it with a {@code WebClientResponseException}. A write ends in the same two
 * ways, but leaves at most once.
 */
public interface GitLabCalls {

    /** The numeric part of a GitLab global ID. */
    static long extractNumericId(String globalId) {
        return GitLabGlobalId.extractNumericId(globalId);
    }

    /** The configured address for links and identity checks. It can be blank or end in a slash. */
    String defaultServerUrl();

    /**
     * The access of the workspace's active connection. A renewed token goes on with it. After a disconnect or a
     * reconnect each call ends with {@link ConnectionEndedException} and sends nothing, so take it once for calls that
     * belong together.
     *
     * @throws IllegalStateException if the workspace has no active GitLab connection or no stored token
     */
    Access ofWorkspace(long workspaceId);

    /** Only this connection and its current credential may serve the request, including retries. */
    default Access ofWorkspace(long workspaceId, long connectionId) {
        return ofWorkspace(workspaceId, connectionId, ConnectionPurpose.WORK);
    }

    /** As {@link #ofWorkspace(long, long)}, retaining this purpose on each attempt. */
    Access ofWorkspace(long workspaceId, long connectionId, ConnectionPurpose purpose);

    /** Only this connection and credential may serve the request, including retries. */
    Access ofWorkspace(long workspaceId, ConnectionFencingToken connection);

    /** As {@link #ofWorkspace(long)}, for a purpose that a workspace which is not active can also have. */
    Access ofWorkspace(long workspaceId, ConnectionPurpose purpose);

    /**
     * As {@link #ofWorkspace(long)}, for the check after a restore, on the connection that the caller has read already.
     * What GitLab says about the credential is not recorded on the connection.
     */
    Access afterRestore(long workspaceId, ActiveConnection connection);

    /** What the server at {@code serverUrl} shows to everyone. */
    Access withoutToken(String serverUrl);

    /**
     * What GitLab last said about the calls with the stored token of the workspace: the count that is left, and until when
     * they must wait. Empty if GitLab said nothing since this server started, or if there is no usable connection.
     */
    Optional<RateLimitSnapshot> limitOf(long workspaceId);

    /** The last known rate limit for this connection, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId, long connectionId);

    /** A server as calls and links address it: paths start with a slash, and a configured server can end with one. */
    static String serverUrlOf(String configured) {
        return configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
    }

    interface Access {
        /** The address of the server that is asked, without a slash at its end. A person may see it. */
        String serverUrl();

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

        /**
         * GraphQL for reads. It refuses a mutation. Each execution ends as {@link #read} does, but the client puts the
         * cause into a {@code GraphQlTransportException}.
         *
         * @param longest for all attempts of one execution together, so the caller waits without a time of its own
         */
        HttpGraphQlClient graphQl(Duration longest);

        /**
         * As {@link #graphQl(Duration)}. Before the caller gets an answer, {@code answeredAt} gets its time by the clock of
         * GitLab, from the {@code Date} header, because no GraphQL field has it. An answer without a readable header gives
         * no time.
         */
        HttpGraphQlClient datedGraphQl(Duration longest, Consumer<Instant> answeredAt);

        /**
         * As {@link #graphQl(Duration)}, for a caller that writes: a mutation leaves once, and {@code guard} is asked as the
         * last step before that. A limit means that GitLab wrote nothing.
         */
        HttpGraphQlClient graphQl(Duration longest, ProviderWriteGuard guard);
    }
}
