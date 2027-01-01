package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/**
 * The GraphQL client of {@link GitLabCalls} for a workspace, and the pace of a job that reads page after page.
 *
 * <p>GitLab counts the calls of a token, and a self-managed GitLab can report no count. A job then assumes
 * {@link GitLabSyncConstants#DEFAULT_RATE_LIMIT}. That number is ours, so no page shows it.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGraphQlClientProvider {
    private static final Logger log = LoggerFactory.getLogger(GitLabGraphQlClientProvider.class);

    /** GitLab starts a new window each minute. */
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(70);

    private static final Duration PAUSE_WITHOUT_RESET = Duration.ofSeconds(1);

    private final GitLabCalls gitlab;

    public GitLabGraphQlClientProvider(GitLabCalls gitlab) {
        this.gitlab = gitlab;
    }

    /**
     * A client for reads with the connection that the workspace has now. After a disconnect or a reconnect it sends
     * nothing, so take it once for reads that belong together.
     *
     * @param longest for all attempts of one read together
     * @throws IllegalStateException if the workspace has no active connection or no stored token
     */
    public HttpGraphQlClient forScope(Long workspaceId, Duration longest) {
        return GitLabReadTarget.access(gitlab, workspaceId).graphQl(longest);
    }

    public HttpGraphQlClient forConnection(long workspaceId, ConnectionFencingToken grant, Duration longest) {
        return gitlab.ofWorkspace(workspaceId, grant).graphQl(longest);
    }

    /** As {@link #forScope(Long, Duration)}, with the time of each answer: {@link GitLabCalls.Access#datedGraphQl}. */
    public HttpGraphQlClient forScope(Long workspaceId, Duration longest, Consumer<Instant> answeredAt) {
        return GitLabReadTarget.access(gitlab, workspaceId).datedGraphQl(longest, answeredAt);
    }

    /** Before the next page of a job: waits for the new window when the count of the token is nearly spent. */
    public void waitIfRateLimitLow(Long workspaceId) throws InterruptedException {
        var limit = ScmReadTarget.limit(gitlab, workspaceId).orElse(null);
        int remaining = remaining(limit);
        if (limit == null || remaining >= GitLabSyncConstants.CRITICAL_REMAINING_THRESHOLD) return;
        Duration pause =
                limit.resetAt() == null ? PAUSE_WITHOUT_RESET : Duration.between(Instant.now(), limit.resetAt());
        if (!pause.isPositive()) return;
        if (pause.compareTo(LONGEST_PAUSE) > 0) pause = LONGEST_PAUSE;
        log.warn(
                "Pausing before the GitLab rate limit is spent: scopeId={}, remaining={}, waitSeconds={}, resetAt={}",
                workspaceId,
                remaining,
                pause.toSeconds(),
                limit.resetAt());
        Thread.sleep(pause);
    }

    public int getRateLimitRemaining(Long workspaceId) {
        return remaining(ScmReadTarget.limit(gitlab, workspaceId).orElse(null));
    }

    /** A closed window has no count, so the new one starts with all calls. */
    private static int remaining(@Nullable RateLimitSnapshot limit) {
        if (limit == null) return GitLabSyncConstants.DEFAULT_RATE_LIMIT;
        if (limit.remaining() != null) return limit.remaining();
        return limit.limit() == null ? GitLabSyncConstants.DEFAULT_RATE_LIMIT : limit.limit();
    }
}
