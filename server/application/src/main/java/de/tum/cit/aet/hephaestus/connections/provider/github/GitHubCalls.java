package de.tum.cit.aet.hephaestus.connections.provider.github;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * GitHub's REST and GraphQL APIs. The caller names whose access it uses and never gets the token.
 *
 * <p>A read repeats after an outage and waits for no limit: it ends with {@link ProviderReply.ThrottleException}, and
 * the job waits. Every other refusal ends it with a {@code WebClientResponseException}. A write ends in the same two
 * ways, but leaves at most once. A GraphQL client gives each of these failures as the cause of its
 * {@code GraphQlTransportException}.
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

    /** Only this connection and its current credential may serve the request, including retries. */
    default Access ofWorkspace(long workspaceId, long connectionId) {
        return ofWorkspace(workspaceId, connectionId, ConnectionPurpose.WORK);
    }

    /** As {@link #ofWorkspace(long, long)}, retaining this purpose on each attempt. */
    Access ofWorkspace(long workspaceId, long connectionId, ConnectionPurpose purpose);

    /** As {@link #ofWorkspace(long)}, for a purpose that a workspace which is not active can also have. */
    Access ofWorkspace(long workspaceId, ConnectionPurpose purpose);

    /**
     * As {@link #ofWorkspace(long)}, for the connection that the caller has read already. If that one has ended since, no
     * request leaves.
     */
    Access ofWorkspace(long workspaceId, ConnectionFencingToken connection);

    /**
     * As {@link #ofWorkspace(long, ConnectionFencingToken)}, for the check after a restore. What GitHub says about the
     * credential is not recorded on the connection.
     */
    Access afterRestore(long workspaceId, ConnectionFencingToken connection);

    /** The access of an installation of this server's App, whether or not a workspace is connected to it. */
    Access ofInstallation(long installationId);

    /**
     * The access of the token that the configuration of this server names for public data of GitHub. Empty without one. No
     * workspace is behind it. If GitHub refuses it, no connection hears of it.
     */
    Optional<Access> ofThisServer();

    /**
     * What GitHub last said about the workspace's GraphQL calls, with the time until which they wait. Empty when it has
     * answered none since this server started, and when the workspace has no active GitHub connection. It asks GitHub
     * nothing.
     */
    Optional<RateLimitSnapshot> limitOf(long workspaceId);

    /** The last known rate limit for this connection, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId, long connectionId);

    interface Access extends Rest {
        /**
         * A GraphQL client that only reads: it refuses a mutation.
         *
         * @param longest for all attempts of one read together
         * @throws RuntimeException if there is no usable credential now, for example because the installation is gone
         */
        HttpGraphQlClient graphQl(Duration longest);

        /**
         * As {@link #graphQl(Duration)}, for a caller that decides about each answer itself. An answer with the status 200
         * comes out also when it names a limit. The next call waits for that limit all the same.
         *
         * @param seen gets the status and the headers of each answer, before the answer itself comes out
         */
        HttpGraphQlClient graphQlAnswers(Duration longest, Consumer<ProviderReply.Exchange> seen);

        /**
         * As {@link #graphQl(Duration)}, for a caller that also writes. A mutation leaves once. After an outage it may have
         * arrived, so only its writer can read GitHub and decide. Its answer comes out also beside a limit if it has a
         * value, because then it has written.
         *
         * @param longest also for the answer to a mutation, once it leaves
         * @param guard asked with {@code scm.graphql.<operation>} as the last step before a mutation leaves
         */
        HttpGraphQlClient graphQl(Duration longest, ProviderWriteGuard guard);
    }

    /** The REST half. */
    interface Rest {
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
         * @param payload null for a request without a body
         * @param guard asked with {@code operation} as the last step before the request leaves. What it throws comes
         *     out as it is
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
