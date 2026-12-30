package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import java.time.Duration;
import java.util.ArrayList;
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
 * request exposes no closing references. The route returns issues of any project; only the iids of
 * this project's own issues are kept, and a reference into another project is dropped, for the same
 * reason a number from elsewhere must not resolve here.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabClosingIssueClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabClosingIssueClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final GitLabCalls gitlab;

    public GitLabClosingIssueClient(GitLabCalls gitlab) {
        this.gitlab = gitlab;
    }

    /**
     * @return the iids of this project's issues the merge request closes, or {@code null} when the
     *     route could not be read, which leaves the stored set as it was
     */
    public @Nullable List<Integer> closesIssues(Long scopeId, long projectId, int mrIid) {
        try {
            var issues = gitlab.ofWorkspace(scopeId)
                    .read(
                            REQUEST_TIMEOUT,
                            new ParameterizedTypeReference<List<@Nullable IssueRef>>() {},
                            "/projects/{project}/merge_requests/{iid}/closes_issues?per_page=100",
                            projectId,
                            mrIid);
            String next = issues.getHeaders().getFirst("X-Next-Page");
            if (next != null && !next.isBlank()) return null;
            return ownIids(issues.getBody(), projectId);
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
    record IssueRef(long id, @JsonProperty("project_id") long projectId, int iid) {}

    static @Nullable List<Integer> ownIids(@Nullable List<@Nullable IssueRef> issues, long projectId) {
        // A server can omit pagination headers. Never replace the mirror from a possibly truncated page.
        if (issues == null || issues.size() >= 100) return null;
        List<Integer> iids = new ArrayList<>();
        for (var issue : issues) {
            if (issue == null || issue.id() <= 0 || issue.iid() <= 0 || issue.projectId() <= 0) return null;
            if (issue.projectId() == projectId) iids.add(issue.iid());
        }
        return iids;
    }
}
