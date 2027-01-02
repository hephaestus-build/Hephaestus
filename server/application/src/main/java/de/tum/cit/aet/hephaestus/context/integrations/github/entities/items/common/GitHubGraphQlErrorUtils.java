package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

/**
 * Utility class for analyzing GitHub GraphQL API errors.
 * <p>
 * GitHub's GraphQL API reports an error type beside its message.
 * Spring exposes standard extensions separately, but retains the native fields in the response map.
 */
public final class GitHubGraphQlErrorUtils {

    private GitHubGraphQlErrorUtils() {
        // Utility class - prevent instantiation
    }

    /** Whether a single-repository query refused access to the repository itself. */
    public static boolean isRepositoryAccessRefusal(ClientGraphQlResponse response) {
        if (detectTransientError(response) != null) return false;
        var errors = response.getErrors();
        for (int index = 0; index < errors.size(); index++) {
            String type = errorType(response, index);
            List<Object> path = errors.get(index).getParsedPath();
            if (type != null
                    && Set.of("NOT_FOUND", "FORBIDDEN", "UNAUTHORIZED").contains(type)
                    && (path.isEmpty() || path.equals(List.of("repository")))) {
                // A pathless refusal applies to this single-repository query; it does not prove deletion.
                return true;
            }
        }
        return false;
    }

    /**
     * Reads the native GitHub error type that Spring retains in its response map, or its standard extension.
     */
    public static @Nullable String errorType(ClientGraphQlResponse response, int index) {
        return ProviderReply.errorType(response, index);
    }

    // Transient Error Detection for Retry Logic

    /**
     * Checks if the GraphQL response contains a transient error that should be retried.
     * <p>
     * Transient errors include:
     * <ul>
     *   <li>GitHub timeout responses ("couldn't respond in time", "Something went wrong")</li>
     *   <li>Rate limit errors in the GraphQL response</li>
     *   <li>Server-side errors (INTERNAL_ERROR)</li>
     * </ul>
     *
     * @param response the GraphQL response to check
     * @return the transient error info if found, null otherwise
     */
    @Nullable
    public static TransientError detectTransientError(@Nullable ClientGraphQlResponse response) {
        if (response == null || response.getErrors().isEmpty()) return null;
        var now = Instant.now();
        return switch (ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), now)) {
            case ProviderReply.Throttled throttle ->
                new TransientError(
                        TransientErrorType.RATE_LIMIT, "GitHub rate limit", Duration.between(now, throttle.until()));
            case ProviderReply.Failed failed ->
                switch (failed.kind()) {
                    case TIMEOUT -> new TransientError(TransientErrorType.TIMEOUT, failed.reason());
                    case SERVER -> new TransientError(TransientErrorType.SERVER_ERROR, failed.reason());
                    case RESOURCE_LIMIT -> new TransientError(TransientErrorType.RESOURCE_LIMIT, failed.reason());
                    case CLIENT, UNKNOWN -> null;
                };
            default -> null;
        };
    }

    /**
     * Types of transient errors that can occur in GraphQL responses.
     */
    public enum TransientErrorType {
        /** GitHub couldn't respond in time - retry after short delay */
        TIMEOUT,
        /** Rate limit hit - need longer backoff (1 minute minimum for secondary) */
        RATE_LIMIT,
        /** Server-side error - retry with exponential backoff */
        SERVER_ERROR,
        /** Resource limits exceeded (Sept 2025) - reduce query complexity */
        RESOURCE_LIMIT,
    }

    /**
     * Information about a transient error detected in a GraphQL response.
     *
     * @param type the type of transient error
     * @param message a fixed summary or GitHub's error type, never its error text, which can name private resources
     */
    public record TransientError(TransientErrorType type, String message, Duration waitTime) {
        public TransientError(TransientErrorType type, String message) {
            this(
                    type,
                    message,
                    switch (type) {
                        case TIMEOUT -> Duration.ofSeconds(5);
                        case RATE_LIMIT -> ProviderReply.UNNAMED_WAIT;
                        case SERVER_ERROR -> Duration.ofSeconds(10);
                        case RESOURCE_LIMIT -> Duration.ZERO;
                    });
        }

        public Duration getRecommendedWait() {
            return waitTime;
        }

        public boolean isRetryable() {
            return true;
        }
    }
}
