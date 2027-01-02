package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.IssueRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Asks GitLab itself whether the stored issues that a merge request closes are all of them. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabClosingInventory {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final int PAGE = 100;
    private static final String REQUEST = "/projects/{project}/merge_requests/{iid}";

    private final GitLabCalls gitlab;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Request(
            @JsonProperty("project_id") long projectId,
            int iid,
            @Nullable String sha,
            @Nullable String title,
            @Nullable String description) {}

    /** False also when GitLab lists an issue that this reader may not read. The answer does not tell which. */
    boolean confirms(long workspace, GitLabActivity.Snapshot current, LinkedIssues.Linked linked) {
        // Another gap keeps the section partial, so the answer of GitLab would change nothing.
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || linked.gaps().size() != 1) return false;
        var origin = current.origin();
        try {
            var access = gitlab.ofWorkspace(workspace, current.token());
            var closing = closing(access, origin);
            if (closing == null || !closing.equals(linked.closing())) return false;
            // The words and the commits decide the list. Read last, so that a change before the list shows here.
            var request = access.read(TIMEOUT, Request.class, REQUEST, origin.projectId(), origin.iid())
                    .getBody();
            var work = current.current();
            return request != null
                    && request.projectId() == origin.projectId()
                    && request.iid() == origin.iid()
                    && Objects.equals(request.sha(), work.head())
                    && words(request.title()).equals(words(work.title()))
                    && words(request.description()).equals(words(work.body()));
        } catch (ConnectionEndedException | ProviderReply.ThrottleException stopped) {
            throw stopped;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Null if GitLab lists an issue of another project, or if the list did not come to its end. */
    private static @Nullable Set<Integer> closing(GitLabCalls.Access access, GitLabWorkRepository.Origin origin) {
        var closing = new HashSet<Integer>();
        for (int page = 1; ; page++) {
            var answer = access.<List<@Nullable IssueRef>>read(
                    TIMEOUT,
                    new ParameterizedTypeReference<>() {},
                    REQUEST + "/closes_issues?per_page={limit}&page={page}",
                    origin.projectId(),
                    origin.iid(),
                    PAGE,
                    page);
            var issues = answer.getBody();
            if (issues == null) return null;
            for (var issue : issues) {
                if (issue == null
                        || issue.projectId() != origin.projectId()
                        || issue.iid() <= 0
                        // A repeated issue means that the list moved, or that the server ignores the page.
                        || !closing.add(issue.iid())) return null;
            }
            String next = answer.getHeaders().getFirst("X-Next-Page");
            // A server can leave the header out. Then only a page that is not full is the last one.
            if (issues.size() < PAGE && (next == null || next.isBlank())) return closing;
            if (issues.isEmpty()) return null;
        }
    }

    private static String words(@Nullable String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace("\0", "");
    }
}
