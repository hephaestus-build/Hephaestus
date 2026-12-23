package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/**
 * Gives our GraphQL documents to the client of GitLab, and paces a job that reads page after page.
 *
 * <p>GitLab counts the calls of a token, and a self-managed GitLab can report no count. A job then assumes
 * {@link GitLabSyncConstants#DEFAULT_RATE_LIMIT}. That number is ours, so no page shows it.
 */
@NamedInterface(name = "gitlab-common", propagate = false)
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGraphQlClientProvider {
    private static final Logger log = LoggerFactory.getLogger(GitLabGraphQlClientProvider.class);

    /** GitLab starts a new window each minute. */
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(70);

    private static final Duration PAUSE_WITHOUT_RESET = Duration.ofSeconds(1);

    private static final DocumentSource DOCUMENTS = new FragmentMergingDocumentSource(
            List.of(
                    new ClassPathResource("graphql/gitlab/operations/"),
                    new ClassPathResource("graphql/gitlab/fragments/")),
            List.of(".graphql", ".gql"),
            List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql")));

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
        return forReads(gitlab.ofWorkspace(workspaceId), longest);
    }

    public HttpGraphQlClient forReads(GitLabCalls.Access access, Duration longest) {
        return access.graphQl(longest, DOCUMENTS);
    }

    /** As {@link #forReads}, for a caller that writes: a mutation asks {@code guard} first and is sent once. */
    public HttpGraphQlClient forWrites(GitLabCalls.Access access, Duration longest, ProviderWriteGuard guard) {
        return access.graphQl(longest, DOCUMENTS, guard);
    }

    /** Before the next page of a job: waits for the new window when the count of the token is nearly spent. */
    public void waitIfRateLimitLow(Long workspaceId) throws InterruptedException {
        var limit = gitlab.limitOf(workspaceId).orElse(null);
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
        return remaining(gitlab.limitOf(workspaceId).orElse(null));
    }

    /** A closed window has no count, so the new one starts with all calls. */
    private static int remaining(@Nullable RateLimitSnapshot limit) {
        if (limit == null) return GitLabSyncConstants.DEFAULT_RATE_LIMIT;
        if (limit.remaining() != null) return limit.remaining();
        return limit.limit() == null ? GitLabSyncConstants.DEFAULT_RATE_LIMIT : limit.limit();
    }
}
