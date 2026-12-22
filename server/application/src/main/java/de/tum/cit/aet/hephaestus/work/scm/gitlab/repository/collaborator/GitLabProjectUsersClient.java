package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.collaborator;

import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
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

    private final GitLabTokenService tokenService;
    private final GitLabGraphQlClientProvider rateLimit;
    private final WebClient webClient;

    public GitLabProjectUsersClient(
            GitLabTokenService tokenService, GitLabGraphQlClientProvider rateLimit, GitLabWebClients webClients) {
        this.tokenService = tokenService;
        this.rateLimit = rateLimit;
        this.webClient = webClients.builder().build();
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
        var access = tokenService.access(scopeId);
        for (int page = 1; page <= MAX_PAGINATION_PAGES; page++) {
            rateLimit.waitIfRateLimitLow(scopeId);
            ResponseEntity<List<ProjectUser>> response = read(scopeId, access, projectId, page);
            List<ProjectUser> users = response == null ? null : response.getBody();
            String next = response == null ? null : response.getHeaders().getFirst("X-Next-Page");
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

    private @Nullable ResponseEntity<List<ProjectUser>> read(
            Long scopeId, ServerAccess access, long projectId, int page) {
        try {
            return webClient
                    .get()
                    .uri(
                            access.serverUrl() + "/api/v4/projects/{project}/users?per_page=100&page={page}",
                            projectId,
                            page)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + access.token())
                    .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId)
                    .retrieve()
                    .toEntity(new ParameterizedTypeReference<List<ProjectUser>>() {})
                    .doOnNext(answer -> rateLimit.updateRateLimit(scopeId, answer.getHeaders()))
                    .block(REQUEST_TIMEOUT);
        } catch (WebClientResponseException refusal) {
            rateLimit.updateRateLimit(scopeId, refusal.getHeaders());
            if (ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.Throttled(Instant until)) {
                var throttle = new ProviderReply.ThrottleException(until);
                throttle.initCause(refusal);
                throw throttle;
            }
            throw refusal;
        }
    }

    private record ProjectUser(@Nullable Long id) {}
}
