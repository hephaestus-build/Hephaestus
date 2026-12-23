package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Absent while GitLab is off on this server, so no token goes to GitLab then and the stored one stays. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabTokenCheck implements TokenCheck {

    private static final Logger log = LoggerFactory.getLogger(GitLabTokenCheck.class);
    private static final Answer UNANSWERED = new Answer.Unanswered("GitLab did not confirm this token");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** For all pages of one list of projects. */
    private static final Duration PROJECTS_TIMEOUT = Duration.ofSeconds(30);

    private static final String PROJECTS_PATH = "/api/v4/groups/{group}/projects?include_subgroups=true"
            + "&with_shared=false&simple=true&order_by=id&per_page=100&page={page}";

    private final ScmServerEndpointPolicy endpoints;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * The token must read the group that the connection follows, on the connection's own server. The group is asked
     * for by its ID, so a group that was renamed on GitLab still accepts a new token.
     *
     * <p>If the workspace monitors projects, the token must also read them. GitLab shows a public project to everyone,
     * so a private one is the evidence. Without one, the token must read every monitored project.
     */
    @Override
    public Answer check(Question question) {
        long groupId =
                Long.parseLong(Objects.requireNonNull(question.accountId(), "A GitLab connection follows one group"));
        String server = question.serverUrl().replaceAll("/+$", "");
        String token = question.token();
        GitLabTokenValidationService.@Nullable GitLabGroupResponse group;
        boolean readsMonitored;
        try {
            WebClient client = endpoints.clientFor(server);
            group = client.get()
                    .uri(server + GitLabTokenValidationService.GROUP_IDENTITY_PATH, groupId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .bodyToMono(GitLabTokenValidationService.GitLabGroupResponse.class)
                    .block(REQUEST_TIMEOUT);
            readsMonitored = question.monitored().isEmpty()
                    || readsMonitored(client, server, groupId, token, question.monitored());
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 401) {
                return new Answer.Refused(
                        "GitLab does not accept this token. Check that you copied all of it and that it has not expired.");
            }
            if (status == 403 || status == 404) {
                return new Answer.Refused(
                        "This token cannot read the GitLab group of this workspace. Use a token with access to that group.");
            }
            log.warn("GitLab token check failed: groupId={}, status={}", groupId, status);
            return UNANSWERED;
        } catch (RuntimeException e) {
            log.warn(
                    "GitLab token check failed: groupId={}, error={}",
                    groupId,
                    e.getClass().getSimpleName());
            return UNANSWERED;
        }
        if (group == null || !Objects.equals(groupId, group.id())) return UNANSWERED;
        if (!readsMonitored) {
            return new Answer.Refused(
                    "This token cannot read the projects that this workspace monitors. Use a token with access to them.");
        }
        return new Answer.Confirmed(new GitLabConfig(server, groupId, null));
    }

    private static boolean readsMonitored(
            WebClient client, String server, long groupId, String token, List<Long> monitored) {
        return Boolean.TRUE.equals(projects(client, server + PROJECTS_PATH + "&visibility=private", groupId, token)
                        .any(monitored::contains)
                        .block(PROJECTS_TIMEOUT))
                || Boolean.TRUE.equals(projects(client, server + PROJECTS_PATH, groupId, token)
                        .collect(Collectors.toSet())
                        .map(readable -> readable.containsAll(monitored))
                        .block(PROJECTS_TIMEOUT));
    }

    /** The IDs of the projects in the group that the token reads, page by page. */
    private static Flux<Long> projects(WebClient client, String uri, long groupId, String token) {
        return page(client, uri, groupId, token, "1")
                .expand(page -> {
                    // Only GitLab's next-page header proves whether the list ends here.
                    String next = page.getHeaders().getFirst(GitLabTokenValidationService.NEXT_PAGE_HEADER);
                    if (next == null)
                        return Mono.error(new IllegalStateException("The list of projects is incomplete"));
                    return next.isBlank() ? Mono.empty() : page(client, uri, groupId, token, next);
                })
                .flatMapIterable(page -> Objects.requireNonNull(page.getBody()))
                .mapNotNull(GitLabTokenValidationService.GitLabProjectItem::id);
    }

    private static Mono<ResponseEntity<List<GitLabTokenValidationService.GitLabProjectItem>>> page(
            WebClient client, String uri, long groupId, String token, String page) {
        return client.get()
                .uri(uri, groupId, page)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .toEntityList(GitLabTokenValidationService.GitLabProjectItem.class);
    }
}
