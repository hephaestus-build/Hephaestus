package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabReadTarget;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;

/**
 * The issues GitLab lists as closing candidates for a merge request, from
 * {@code GET /projects/:id/merge_requests/:iid/closes_issues} — a REST route, since the GraphQL merge
 * request exposes no closing references. The route returns issues of any project; only the identities of
 * this project's own issues are kept, and a reference into another project is dropped, for the same
 * reason a number from elsewhere must not resolve here.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabClosingIssueClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabClosingIssueClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final int PAGE = 100;
    private static final String REQUEST = "/projects/{project}/merge_requests/{iid}";

    private final GitLabCalls gitlab;

    public GitLabClosingIssueClient(GitLabCalls gitlab) {
        this.gitlab = gitlab;
    }

    /**
     * @return every issue that the merge request closes, also those of other projects, or {@code null} when the list
     *     was not read to its end, which leaves the stored set as it was
     */
    public @Nullable List<IssueRef> closesIssues(Long scopeId, long projectId, int mrIid) {
        try {
            return read(GitLabReadTarget.access(gitlab, scopeId), projectId, mrIid);
        } catch (RuntimeException e) {
            return unread(projectId, mrIid, e);
        }
    }

    /**
     * As {@link #closesIssues}, for the review of {@code reviewed}. Also {@code null} when GitLab now has another head,
     * title or description, because these and the commits decide the list.
     *
     * @throws ProviderReply.ThrottleException when GitLab limits the read, so that the review waits
     * @throws ConnectionEndedException when the connection ended during the read
     */
    public @Nullable List<IssueRef> closesIssues(Long scopeId, long projectId, int mrIid, Reviewed reviewed) {
        try {
            var access = GitLabReadTarget.access(gitlab, scopeId);
            var closing = read(access, projectId, mrIid);
            if (closing == null) return null;
            // Read last, so that a change during the read of the list shows here.
            var now = access.read(REQUEST_TIMEOUT, Reviewed.class, REQUEST, projectId, mrIid)
                    .getBody();
            return now != null && now.same(reviewed) ? closing : null;
        } catch (ConnectionEndedException | ProviderReply.ThrottleException stopped) {
            throw stopped;
        } catch (RuntimeException e) {
            return unread(projectId, mrIid, e);
        }
    }

    private static @Nullable List<IssueRef> read(GitLabCalls.Access access, long projectId, int mrIid) {
        var closing = new LinkedHashSet<IssueRef>();
        for (int page = 1; ; page++) {
            var answer = access.<List<@Nullable IssueRef>>read(
                    REQUEST_TIMEOUT,
                    new ParameterizedTypeReference<>() {},
                    REQUEST + "/closes_issues?per_page={limit}&page={page}",
                    projectId,
                    mrIid,
                    PAGE,
                    page);
            var issues = answer.getBody();
            if (issues == null) return null;
            for (var issue : issues) {
                if (issue == null || issue.id() <= 0 || issue.iid() <= 0 || issue.projectId() <= 0) return null;
                // A repeated issue means that the list moved, or that the server ignores the page.
                if (!closing.add(issue)) return null;
            }
            String next = answer.getHeaders().getFirst("X-Next-Page");
            // A server can leave the header out. Then only a page that is not full is the last one.
            if (issues.size() < PAGE && (next == null || next.isBlank())) return List.copyOf(closing);
            if (issues.isEmpty()) return null;
        }
    }

    private static @Nullable List<IssueRef> unread(long projectId, int mrIid, RuntimeException failure) {
        log.warn(
                "Could not read the issues a merge request closes: projectId={}, iid={}, reason={}",
                projectId,
                mrIid,
                failure.getClass().getSimpleName());
        return null;
    }

    /** What decides the list of a merge request, next to the messages of the commits of its head. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reviewed(
            @Nullable String sha,
            @Nullable String title,
            @Nullable String description) {
        private boolean same(Reviewed other) {
            return Objects.equals(sha, other.sha)
                    && words(title).equals(words(other.title))
                    && words(description).equals(words(other.description));
        }

        /** The stored text has no NUL, and GitLab can send either line end. */
        private static String words(@Nullable String text) {
            return text == null ? "" : text.replace("\r\n", "\n").replace("\0", "");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IssueRef(
            long id, @JsonProperty("project_id") long projectId, int iid) {}
}
