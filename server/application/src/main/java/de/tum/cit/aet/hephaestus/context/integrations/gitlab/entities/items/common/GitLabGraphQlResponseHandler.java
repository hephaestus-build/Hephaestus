package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.metrics.GitLabMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/**
 * Says whether a sync can use an answer of GitLab's GraphQL API, and why not. The client waits for a limit before an
 * answer comes here, so an answer that still reports a limit ends the listing.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGraphQlResponseHandler {

    private final MeterRegistry meters;

    public GitLabGraphQlResponseHandler(MeterRegistry meters) {
        this.meters = meters;
        for (String category :
                List.of("retryable", "not_found", "auth_error", "forbidden", "client_error", "unknown")) {
            errors(category);
        }
    }

    /**
     * Result of handling a GraphQL response.
     *
     * @param action what the caller should do next
     * @param reply why GitLab gave no usable answer, or null when CONTINUE or when GitLab named no error
     */
    public record HandleResult(Action action, @Nullable ProviderReply reply) {
        public enum Action {
            /** Response is valid — proceed with data processing. */
            CONTINUE,
            /** Unrecoverable error — caller should abort the pagination loop. */
            ABORT,
        }
    }

    /**
     * Validates a GraphQL response and classifies errors.
     *
     * @param response the raw GraphQL response (may be null)
     * @param context human-readable description for log messages (e.g. "issues for project X")
     * @param log the caller's logger
     * @return action to take, or {@code CONTINUE} if response is valid
     */
    public HandleResult handle(@Nullable ClientGraphQlResponse response, String context, Logger log) {
        ProviderReply reply = errorIn(response);
        if (response != null && response.isValid() && !(reply instanceof ProviderReply.Throttled)) {
            if (reply != null) {
                log.warn("Partial GraphQL errors (data still valid): context={}, reply={}", context, reply);
            }
            return new HandleResult(HandleResult.Action.CONTINUE, null);
        }

        if (reply != null) {
            log.warn("GraphQL error classified: context={}, reply={}", context, reply);
            return new HandleResult(HandleResult.Action.ABORT, reply);
        }

        // No classification possible — generic failure
        var errors = response == null
                ? "null response"
                : Objects.requireNonNull(response).getErrors();
        log.warn("GraphQL request failed (unclassified): context={}, errors={}", context, errors);
        return new HandleResult(HandleResult.Action.ABORT, null);
    }

    /** What the errors of an answer mean, or null when it has none. It counts each answer with errors, except a limit. */
    public @Nullable ProviderReply errorIn(@Nullable ClientGraphQlResponse response) {
        if (response == null || response.getErrors().isEmpty()) return null;
        ProviderReply reply =
                ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), Instant.now());
        String category = switch (reply) {
            // The client counts each limit when GitLab sends it.
            case ProviderReply.Throttled ignored -> null;
            case ProviderReply.NotFound() -> "not_found";
            case ProviderReply.AuthLost() -> "auth_error";
            case ProviderReply.Forbidden() -> "forbidden";
            case ProviderReply.Failed failed ->
                switch (failed.kind()) {
                    case SERVER, TIMEOUT -> "retryable";
                    case CLIENT, RESOURCE_LIMIT -> "client_error";
                    case UNKNOWN -> "unknown";
                };
            case ProviderReply.Ok() -> "unknown";
        };
        if (category != null) errors(category).increment();
        return reply;
    }

    private Counter errors(String category) {
        return meters.counter(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL, "category", category);
    }

    /**
     * Whether one page of the connection at {@code connectionPath} is whole: its {@code nodes} is a list and its
     * {@code pageInfo.hasNextPage} a boolean. A group the token cannot read comes back as {@code group: null} with no
     * error, and a null or omitted field decodes as an empty list or {@code false}, so without this check such a page
     * reads as an empty or last page. A real {@code nodes: []} is whole.
     *
     * @param response       a response {@link #handle} let through
     * @param connectionPath the connection's path in the response, such as {@code group.groupMembers}
     * @return true if the page says both what it lists and whether more follows
     */
    public boolean isWholePage(ClientGraphQlResponse response, String connectionPath) {
        Object nodes = response.field(connectionPath + ".nodes").getValue();
        Object hasNextPage =
                response.field(connectionPath + ".pageInfo.hasNextPage").getValue();
        return nodes instanceof List<?> && hasNextPage instanceof Boolean;
    }

    boolean isProject(ClientGraphQlResponse response, long nativeId) {
        return ("gid://gitlab/Project/" + nativeId)
                .equals(response.field("project.id").getValue());
    }

    /**
     * Whether one page is whole, as {@link #isWholePage} says, GitLab answered for the project {@code nativeId}, and the
     * page names each of its entries. The queries name a project by its path, which can belong to another project now.
     *
     * <p>A page with a field error, with a null entry, or with no entry while more pages follow does not name them all.
     * {@link #isWholePage} lets such a page through: its other callers check the entries themselves, and a backfill goes
     * on with the entries that it can read.
     */
    public boolean isWholePageOf(ClientGraphQlResponse response, long nativeId, String connectionPath) {
        if (!response.getErrors().isEmpty()
                || !isProject(response, nativeId)
                || !isWholePage(response, connectionPath)) {
            return false;
        }
        List<?> nodes =
                Objects.requireNonNull(response.field(connectionPath + ".nodes").getValue());
        boolean more = Boolean.TRUE.equals(
                response.field(connectionPath + ".pageInfo.hasNextPage").getValue());
        return nodes.isEmpty() ? !more : nodes.stream().allMatch(Objects::nonNull);
    }

    /**
     * Checks whether a pagination cursor is stuck in a loop (same value as previous page).
     *
     * @param currentCursor  the cursor returned by the current page
     * @param previousCursor the cursor from the previous page
     * @param context        human-readable description for log messages
     * @param log            the caller's logger
     * @return true if a loop is detected (caller should break)
     */
    public boolean isPaginationLoop(
            @Nullable String currentCursor, @Nullable String previousCursor, String context, Logger log) {
        if (currentCursor != null && currentCursor.equals(previousCursor)) {
            log.error(
                    "Pagination loop detected (same cursor returned twice): context={}, cursor={}",
                    context,
                    currentCursor);
            return true;
        }
        return false;
    }

    /**
     * Whether GitLab answered for the group {@code nativeId}. The queries name a group by its path, which can belong to
     * another group now.
     */
    public static boolean isGroup(ClientGraphQlResponse response, long nativeId) {
        return ("gid://gitlab/Group/" + nativeId)
                .equals(response.field("group.id").getValue());
    }
}
