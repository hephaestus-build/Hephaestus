package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier.ClassificationResult;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/**
 * Handles GraphQL response validation, error classification, and rate-limit
 * back-off for GitLab sync services.  Drop-in replacement for the repeated
 * {@code if (response == null || !response.isValid())} blocks that previously
 * treated every failure as an opaque error.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGraphQlResponseHandler {

    private static final long MAX_RATE_LIMIT_WAIT_MS = 120_000;

    private final GitLabExceptionClassifier exceptionClassifier;

    public GitLabGraphQlResponseHandler(GitLabExceptionClassifier exceptionClassifier) {
        this.exceptionClassifier = exceptionClassifier;
    }

    /**
     * Result of handling a GraphQL response.
     *
     * @param action what the caller should do next
     * @param classification classified error details (null when CONTINUE)
     */
    public record HandleResult(Action action, @Nullable ClassificationResult classification) {
        public enum Action {
            /** Response is valid — proceed with data processing. */
            CONTINUE,
            /** Rate-limited — back-off was performed, caller should retry the same page. */
            RETRY,
            /** Unrecoverable error — caller should abort the pagination loop. */
            ABORT,
        }
    }

    /**
     * Validates a GraphQL response and classifies errors.
     * <p>
     * A throttle within the inline wait budget waits until the deadline and returns {@link HandleResult.Action#RETRY}.
     * For all other errors it returns {@link HandleResult.Action#ABORT}.
     *
     * @param response the raw GraphQL response (may be null)
     * @param context human-readable description for log messages (e.g. "issues for project X")
     * @param log the caller's logger
     * @return action to take, or {@code CONTINUE} if response is valid
     */
    public HandleResult handle(@Nullable ClientGraphQlResponse response, String context, Logger log) {
        var classification = exceptionClassifier.classifyGraphQlResponse(response);
        boolean throttled = classification != null && classification.category() == Category.RATE_LIMITED;
        if (response != null && response.isValid() && !throttled) {
            if (classification != null) {
                log.warn(
                        "Partial GraphQL errors (data still valid): context={}, category={}, message={}",
                        context,
                        classification.category(),
                        classification.message());
            }
            return new HandleResult(HandleResult.Action.CONTINUE, null);
        }

        if (classification != null) {
            log.warn(
                    "GraphQL error classified: context={}, category={}, message={}",
                    context,
                    classification.category(),
                    classification.message());

            var wait = classification.suggestedWait();
            if (throttled && wait != null && wait.compareTo(Duration.ofMillis(MAX_RATE_LIMIT_WAIT_MS)) <= 0) {
                log.info("Rate-limited, waiting {}ms before retry: context={}", wait.toMillis(), context);
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new HandleResult(HandleResult.Action.ABORT, classification);
                }
                return new HandleResult(HandleResult.Action.RETRY, classification);
            }

            return new HandleResult(HandleResult.Action.ABORT, classification);
        }

        // No classification possible — generic failure
        var errors = response == null
                ? "null response"
                : Objects.requireNonNull(response).getErrors();
        log.warn("GraphQL request failed (unclassified): context={}, errors={}", context, errors);
        return new HandleResult(HandleResult.Action.ABORT, null);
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
                || !("gid://gitlab/Project/" + nativeId)
                        .equals(response.field("project.id").getValue())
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
