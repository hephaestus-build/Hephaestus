package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenValidationService.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenValidationService.GitLabProjectItem;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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

/** Absent while GitLab is off on this server, so no token goes to GitLab then. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabTokenCheck implements TokenCheck {

    private static final Logger log = LoggerFactory.getLogger(GitLabTokenCheck.class);
    private static final String GROUP_UNVERIFIED =
            "We could not verify the GitLab group. Check that it exists and that the token can read it.";
    private static final Answer UNANSWERED = new Answer.Unanswered("GitLab did not confirm this token");
    /** For one request, and for all chosen projects together. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** For all pages of one list of projects. */
    private static final Duration PROJECTS_TIMEOUT = Duration.ofSeconds(30);

    private static final int CHOSEN_CONCURRENCY = 4;

    /** Without the projects of the group, because the group of the answer can have more than a response may hold. */
    private static final String GROUP_PATH = "/api/v4/groups/{idOrPath}?with_projects=false";

    private static final String PROJECTS_PATH = "/api/v4/groups/{group}/projects?include_subgroups=true"
            + "&with_shared=false&simple=true&order_by=id&per_page=100&page={page}";

    private final ScmServerEndpointPolicy endpoints;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * The token must read the group. The group is asked for by its ID if one is known, so a group that was renamed on
     * GitLab is still found.
     *
     * <p>If the workspace monitors projects, the token must also read them. GitLab shows a public project to everyone,
     * so a private one is the evidence. Without one, the token must read every monitored project.
     */
    @Override
    public Answer check(Question question) {
        String server = question.serverUrl().replaceAll("/+$", "");
        String token = question.token();
        String unreadable = question.accountName() == null
                ? "This token cannot read the GitLab group of this workspace. Use a token with access to that group."
                : GROUP_UNVERIFIED;
        try {
            WebClient client = endpoints.clientFor(server);
            GitLabGroupResponse group = get(client, server + GROUP_PATH, token, idOrPath(question))
                    .bodyToMono(GitLabGroupResponse.class)
                    .block(REQUEST_TIMEOUT);
            if (group == null) return UNANSWERED;
            Long id = group.id();
            String path = group.fullPath();
            if (id == null || id <= 0 || path == null || path.isBlank()) return UNANSWERED;
            if (question.accountId() != null) {
                if (!question.accountId().equals(id.toString())) return UNANSWERED;
            } else if (!path.equalsIgnoreCase(question.accountName())) {
                return new Answer.Refused(unreadable);
            }

            List<Repository> chosen = new ArrayList<>();
            for (Chosen project : chosen(client, server, path, token, question.chosen())) {
                if (project.refused() != null) return project.refused();
                chosen.add(Objects.requireNonNull(project.identity()));
            }
            if (!question.monitored().isEmpty() && !readsMonitored(client, server, id, token, question.monitored())) {
                return new Answer.Refused(
                        "This token cannot read the projects that this workspace monitors. Use a token with access to them.");
            }
            return new Answer.Confirmed(
                    new GitLabConfig(question.serverUrl(), id, null),
                    // GitLab answered for a group, never for a person.
                    new Account(path, AccountType.ORG),
                    chosen);
        } catch (RuntimeException failure) {
            return switch (replyTo(failure)) {
                case ProviderReply.AuthLost _ ->
                    new Answer.Refused(
                            "GitLab does not accept this token. Check that you copied all of it and that it has not expired.");
                // GitLab answers 404 for a group that the token may not see, and 403 for a token without the scope.
                case ProviderReply.Forbidden _ -> new Answer.Refused(GitLabTokenValidationService.FORBIDDEN);
                case ProviderReply.NotFound _ -> new Answer.Refused(unreadable);
                case ProviderReply.Throttled limit ->
                    new Answer.Unanswered("GitLab limits requests and did not confirm this token", limit);
                case ProviderReply reply -> {
                    log.warn(
                            "GitLab token check failed: reply={}, error={}",
                            reply,
                            failure.getClass().getSimpleName());
                    yield UNANSWERED;
                }
            };
        }
    }

    /** GitLab takes the ID and the full path of a group in the same place. */
    private static Object idOrPath(Question question) {
        if (question.accountId() != null) return Long.valueOf(question.accountId());
        return Objects.requireNonNull(question.accountName(), "A GitLab connection follows one group");
    }

    private static WebClient.ResponseSpec get(WebClient client, String uri, String token, Object... variables) {
        return client.get()
                .uri(uri, variables)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
    }

    private static ProviderReply replyTo(Throwable failure) {
        WebClientResponseException refusal = ProviderReply.refusalOf(failure);
        return refusal == null
                ? new ProviderReply.Failed(failure.getClass().getSimpleName())
                : ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
    }

    /** Each chosen project as GitLab reports it, up to the first one that the token cannot follow. */
    private static List<Chosen> chosen(
            WebClient client, String server, String group, String token, Set<Long> projects) {
        List<Chosen> read = Flux.fromIterable(projects)
                .flatMapSequential(
                        id -> get(client, server + "/api/v4/projects/{id}", token, id)
                                .bodyToMono(GitLabProjectItem.class)
                                .switchIfEmpty(Mono.error(() -> misreported(id)))
                                .map(project -> chosen(id, project, group))
                                .onErrorResume(failure -> switch (replyTo(failure)) {
                                    case ProviderReply.Forbidden _, ProviderReply.NotFound _ ->
                                        Mono.just(Chosen.refused(
                                                "Project " + id + " was not found, or this token cannot read it."));
                                    default -> Mono.error(failure);
                                }),
                        CHOSEN_CONCURRENCY)
                .takeUntil(project -> project.refused() != null)
                .collectList()
                .block(REQUEST_TIMEOUT);
        return Objects.requireNonNull(read);
    }

    private static Chosen chosen(long id, GitLabProjectItem project, String group) {
        String path = project.pathWithNamespace();
        if (project.id() == null || project.id() != id || path == null || path.isBlank()) throw misreported(id);
        // The project's own namespace, never a group it is only shared into.
        return GitLabTokenValidationService.isInside(group, path)
                ? new Chosen(new Repository(id, path), null)
                : Chosen.refused("Project " + id + " is not in group " + group + ".");
    }

    private static IllegalStateException misreported(long id) {
        return new IllegalStateException("GitLab misreported project " + id);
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
                .mapNotNull(GitLabProjectItem::id);
    }

    private static Mono<ResponseEntity<List<GitLabProjectItem>>> page(
            WebClient client, String uri, long groupId, String token, String page) {
        return get(client, uri, token, groupId, page).toEntityList(GitLabProjectItem.class);
    }

    /** One of the two is null. */
    private record Chosen(@Nullable Repository identity, Answer.@Nullable Refused refused) {
        static Chosen refused(String reason) {
            return new Chosen(null, new Answer.Refused(reason));
        }
    }
}
