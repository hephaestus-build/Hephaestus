package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The people whom GitLab lets open a project, from {@code GET /projects/:id/users}. The route reads the access that
 * GitLab computed, and names no role. The GraphQL member listing names the role, but in some GitLab versions also a
 * person who only asked to join an invited group, with nothing that tells the two apart.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabProjectUsersClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final GitLabCalls gitlab;
    private final GitLabGraphQlClientProvider rateLimit;

    public GitLabProjectUsersClient(GitLabCalls gitlab, GitLabGraphQlClientProvider rateLimit) {
        this.gitlab = gitlab;
        this.rateLimit = rateLimit;
    }

    /**
     * The GitLab user id of every person with access, read with the scope's own credential and within its request
     * budget.
     *
     * @throws ProviderReply.ThrottleException when GitLab limits the credential
     * @throws WebClientResponseException when GitLab refuses the project or fails
     * @throws GitLabSyncException when a page does not say who has access or whether more follow
     * @throws InterruptedException when the read was interrupted while waiting for the rate limit
     */
    public Set<Long> list(Long scopeId, long projectId) throws InterruptedException {
        Set<Long> ids = new HashSet<>();
        var access = GitLabReadTarget.access(gitlab, scopeId);
        for (int page = 1; page <= MAX_PAGINATION_PAGES; page++) {
            rateLimit.waitIfRateLimitLow(scopeId);
            var response = access.read(
                    REQUEST_TIMEOUT,
                    new ParameterizedTypeReference<List<ProjectUser>>() {},
                    "/projects/{project}/users?per_page=100&page={page}",
                    projectId,
                    page);
            List<ProjectUser> users = response.getBody();
            String next = response.getHeaders().getFirst("X-Next-Page");
            if (users == null || next == null) throw new GitLabSyncException("Invalid page of project users");
            for (ProjectUser user : users) {
                if (user.id() == null) throw new GitLabSyncException("Invalid project user");
                ids.add(user.id());
            }
            if (next.isBlank()) return ids;
            if (!next.equals(String.valueOf(page + 1))) throw new GitLabSyncException("Invalid page of project users");
        }
        throw new GitLabSyncException("Too many pages of project users");
    }

    private record ProjectUser(@Nullable Long id) {}
}
