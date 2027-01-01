package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGroupProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenValidationService.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenValidationService.GitLabProjectItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabTokenValidationService.GitLabTokenResponse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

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
    private static final String GROUP_PATH = "/groups/{idOrPath}?with_projects=false";

    private static final String PROJECTS_PATH = "/groups/{group}/projects?include_subgroups=true"
            + "&with_shared=false&simple=true&order_by=id&per_page=100&page={page}";

    private static final ParameterizedTypeReference<List<GitLabProjectItem>> PROJECTS =
            new ParameterizedTypeReference<>() {};

    private final GitLabClient gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /**
     * The token must read the group. The group is asked for by its ID if one is known, so a group that was renamed on
     * GitLab is still found. The token must also have the scope to write, because a token that only reads fails at the
     * first comment.
     *
     * <p>If the workspace monitors projects, the token must also read them. GitLab shows a public project to everyone,
     * so a private one is the evidence. Without one, the token must read every monitored project.
     */
    @Override
    public Answer check(Question question) {
        String unreadable = question.accountName() == null
                ? "This token cannot read the GitLab group of this workspace. Use a token with access to that group."
                : GROUP_UNVERIFIED;
        try {
            var access = gitlab.ofToken(question.serverUrl(), question.token());
            GitLabGroupResponse group = access.read(
                            REQUEST_TIMEOUT, GitLabGroupResponse.class, GROUP_PATH, idOrPath(question))
                    .getBody();
            if (group == null) return UNANSWERED;
            Long id = group.id();
            String path = group.fullPath();
            if (id == null || id <= 0 || path == null || path.isBlank()) return UNANSWERED;
            if (question.accountId() != null) {
                if (!question.accountId().equals(id.toString())) return UNANSWERED;
            } else if (!path.equalsIgnoreCase(question.accountName())) {
                return new Answer.Refused(unreadable);
            }

            if (lacksTheWriteScope(access)) return new Answer.Refused(GitLabTokenValidationService.FORBIDDEN);

            List<Repository> chosen = new ArrayList<>();
            for (Chosen project : chosen(access, path, question.chosen())) {
                if (project.refused() != null) return project.refused();
                if (project.failure() != null) throw project.failure();
                chosen.add(Objects.requireNonNull(project.identity()));
            }
            if (!question.monitored().isEmpty() && !readsMonitored(access, id, question.monitored())) {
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

    /**
     * Whether GitLab names the scopes of this token and {@code api} is not one of them. If GitLab does not show the
     * token its own scopes, that proves nothing about them.
     */
    static boolean lacksTheWriteScope(GitLabCalls.Access gitlab) {
        try {
            GitLabTokenResponse token = gitlab.read(
                            REQUEST_TIMEOUT, GitLabTokenResponse.class, "/personal_access_tokens/self")
                    .getBody();
            return token != null && token.scopes() != null && !token.scopes().contains("api");
        } catch (RuntimeException failure) {
            return switch (replyTo(failure)) {
                case ProviderReply.Forbidden _, ProviderReply.NotFound _ -> false;
                default -> throw failure;
            };
        }
    }

    /** A failure without an answer says nothing about the token. */
    static ProviderReply replyTo(Throwable failure) {
        var limit = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        if (limit != null) return new ProviderReply.Throttled(limit.until());
        var refusal = ProviderReply.refusalOf(failure);
        return refusal == null
                ? new ProviderReply.Failed(failure.getClass().getSimpleName())
                : ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
    }

    /** Each chosen project as GitLab reports it, up to the first one that the token cannot follow. */
    private static List<Chosen> chosen(GitLabCalls.Access gitlab, String group, Set<Long> projects) {
        List<Chosen> read = Flux.fromIterable(projects)
                .flatMapSequential(
                        id -> Mono.fromCallable(() -> chosen(gitlab, group, id))
                                .subscribeOn(Schedulers.boundedElastic()),
                        CHOSEN_CONCURRENCY)
                .takeUntil(project -> project.identity() == null)
                .collectList()
                .block(REQUEST_TIMEOUT);
        return Objects.requireNonNull(read);
    }

    /** Throws nothing: the reads that still run when the first project decides have nobody to throw to. */
    private static Chosen chosen(GitLabCalls.Access gitlab, String group, long id) {
        try {
            GitLabProjectItem project = gitlab.read(REQUEST_TIMEOUT, GitLabProjectItem.class, "/projects/{id}", id)
                    .getBody();
            String path = project == null ? null : project.pathWithNamespace();
            if (project == null || project.id() == null || project.id() != id || path == null || path.isBlank()) {
                return Chosen.failed(new IllegalStateException("GitLab misreported project " + id));
            }
            // The project's own namespace, never a group it is only shared into.
            return GitLabGroupProjects.isInside(group, path)
                    ? new Chosen(new Repository(id, path), null, null)
                    : Chosen.refused("Project " + id + " is not in group " + group + ".");
        } catch (RuntimeException failure) {
            return switch (replyTo(failure)) {
                case ProviderReply.Forbidden _, ProviderReply.NotFound _ ->
                    Chosen.refused("Project " + id + " was not found, or this token cannot read it.");
                default -> Chosen.failed(failure);
            };
        }
    }

    private static boolean readsMonitored(GitLabCalls.Access gitlab, long groupId, List<Long> monitored) {
        var missing = new HashSet<>(monitored);
        return anyPage(
                        gitlab,
                        PROJECTS_PATH + "&visibility=private",
                        groupId,
                        page -> page.stream().anyMatch(monitored::contains))
                || anyPage(gitlab, PROJECTS_PATH, groupId, page -> {
                    missing.removeAll(page);
                    return missing.isEmpty();
                });
    }

    /** Whether one page of the projects in the group answers the question. It asks for no page after that one. */
    private static boolean anyPage(
            GitLabCalls.Access gitlab, String uri, long groupId, Predicate<Set<Long>> answersIt) {
        Instant end = Instant.now().plus(PROJECTS_TIMEOUT);
        String page = "1";
        while (!page.isBlank()) {
            Duration left = Duration.between(Instant.now(), end);
            if (!left.isPositive()) throw new IllegalStateException("The list of projects took too long");
            var answer = gitlab.read(left, PROJECTS, uri, groupId, page);
            var ids = Objects.requireNonNull(answer.getBody()).stream()
                    .map(GitLabProjectItem::id)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (answersIt.test(ids)) return true;
            // Only GitLab's next-page header proves whether the list ends here.
            page = answer.getHeaders().getFirst(GitLabTokenValidationService.NEXT_PAGE_HEADER);
            if (page == null) throw new IllegalStateException("The list of projects is incomplete");
        }
        return false;
    }

    /** Exactly one of the three is there. */
    private record Chosen(
            @Nullable Repository identity,
            Answer.@Nullable Refused refused,
            @Nullable RuntimeException failure) {
        static Chosen refused(String reason) {
            return new Chosen(null, new Answer.Refused(reason), null);
        }

        static Chosen failed(RuntimeException failure) {
            return new Chosen(null, null, failure);
        }
    }
}
