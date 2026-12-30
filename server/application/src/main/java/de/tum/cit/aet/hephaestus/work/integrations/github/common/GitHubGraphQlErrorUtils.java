package de.tum.cit.aet.hephaestus.work.integrations.github.common;

import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;

/**
 * Utility class for analyzing GitHub GraphQL API errors.
 * <p>
 * GitHub's GraphQL API reports an error type beside its message.
 * Spring exposes standard extensions separately, but retains the native fields in the response map.
 * This utility helps detect specific error types
 * like NOT_FOUND to enable appropriate handling (e.g., soft-deleting stale data
 * rather than logging errors for expected scenarios).
 */
public final class GitHubGraphQlErrorUtils {

    private GitHubGraphQlErrorUtils() {
        // Utility class - prevent instantiation
    }

    /**
     * GitHub GraphQL error type indicating a resource was not found.
     * <p>
     * This occurs when querying for issues, pull requests, or other resources
     * that have been deleted from GitHub but may still exist in our database.
     */
    public static final String ERROR_TYPE_NOT_FOUND = "NOT_FOUND";

    /** A refusal of this pull request, distinct from a throttle or loss of repository access. */
    public static boolean isPullRequestRefused(@Nullable ClientGraphQlResponse response) {
        if (response == null || detectTransientError(response) != null) return false;
        var errors = response.getErrors();
        if (errors.size() != 1 || !errors.getFirst().getParsedPath().equals(List.of("repository", "pullRequest")))
            return false;
        String type = errorType(response, 0);
        return "NOT_FOUND".equals(type) || "FORBIDDEN".equals(type);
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
     * Checks if the GraphQL response contains a NOT_FOUND error for the specified path.
     * <p>
     * GitHub returns NOT_FOUND errors when querying for resources that don't exist,
     * such as deleted issues or pull requests. This is distinct from null data,
     * which indicates no results but not an error condition.
     *
     * @param response the GraphQL response to check
     * @param pathPrefix the path prefix to check for (e.g., "repository.issue" or "repository.pullRequest")
     * @return true if the response contains a NOT_FOUND error at the specified path
     */
    public static boolean isNotFoundError(@Nullable ClientGraphQlResponse response, String pathPrefix) {
        return hasErrorType(response, ERROR_TYPE_NOT_FOUND, pathPrefix);
    }

    /**
     * Checks if the GraphQL response contains an error of the specified type.
     *
     * @param response the GraphQL response to check
     * @param errorType the error type to look for (e.g., "NOT_FOUND", "FORBIDDEN")
     * @param pathPrefix optional path prefix to filter errors (null to check all errors)
     * @return true if a matching error is found
     */
    public static boolean hasErrorType(
            @Nullable ClientGraphQlResponse response, String errorType, @Nullable String pathPrefix) {
        if (response == null) {
            return false;
        }

        List<ResponseError> errors = response.getErrors();
        if (errors == null || errors.isEmpty()) {
            return false;
        }

        for (int index = 0; index < errors.size(); index++) {
            ResponseError error = errors.get(index);
            if (errorType.equals(errorType(response, index)) && matchesPath(error, pathPrefix)) {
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

    /**
     * Checks if the error path matches or is a child of the specified prefix.
     * <p>
     * The path is a list of path segments (strings and integers for array indices).
     * For example, ["repository", "issue"] would match pathPrefix "repository.issue",
     * and ["repository", "issue", "comments"] would also match "repository.issue".
     * However, ["repository"] would NOT match "repository.issue".
     *
     * @param error      the error to check
     * @param pathPrefix the path prefix to match against (must not be null)
     * @return true if the error path starts with the given prefix
     */
    private static boolean matchesPath(ResponseError error, @Nullable String pathPrefix) {
        if (pathPrefix == null) {
            return true;
        }

        // Use getParsedPath() which returns List<Object> with field names (Strings) and array indices (Integers)
        List<Object> path = error.getParsedPath();
        if (path == null || path.isEmpty()) {
            // Fallback: check the string path representation
            String stringPath = error.getPath();
            if (stringPath == null || stringPath.isEmpty()) {
                return false;
            }
            // Only match if the error path is at or under the expected location
            return stringPath.startsWith(pathPrefix);
        }

        // Build the path string from the path segments (excluding array indices)
        StringBuilder pathBuilder = new StringBuilder();
        for (Object segment : path) {
            if (segment instanceof String stringSegment) {
                if (pathBuilder.length() > 0) {
                    pathBuilder.append(".");
                }
                pathBuilder.append(stringSegment);
            }
            // Skip integer indices (array positions)
        }

        String actualPath = pathBuilder.toString();
        // Only match if the error path is at or under the expected location
        return actualPath.startsWith(pathPrefix);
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
