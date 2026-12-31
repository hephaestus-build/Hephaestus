package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabReadTarget;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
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
            var access = GitLabReadTarget.access(gitlab, scopeId);
            var closing = new LinkedHashSet<IssueRef>();
            for (int page = 1; ; page++) {
                var answer = access.<List<@Nullable IssueRef>>read(
                        REQUEST_TIMEOUT,
                        new ParameterizedTypeReference<>() {},
                        "/projects/{project}/merge_requests/{iid}/closes_issues?per_page={limit}&page={page}",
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
        } catch (RuntimeException e) {
            log.warn(
                    "Could not read the issues a merge request closes: projectId={}, iid={}, reason={}",
                    projectId,
                    mrIid,
                    e.getClass().getSimpleName());
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IssueRef(
            long id, @JsonProperty("project_id") long projectId, int iid) {}
}
