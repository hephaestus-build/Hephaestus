package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Reads the access a person or a team has on GitHub now. A membership webhook only says that something changed: a
 * delivery can arrive again after a later change, so its handler applies what GitHub reports at the time it handles
 * it. Each read returns the current role, or empty when the access does not exist; any other failure propagates.
 *
 * <p>A person is read by their GitHub user id, which never changes, so a login renamed after the delivery cannot
 * name someone else. The roles are the ones the hourly reconciliation stores, so the two do not undo each other.
 */
@Component
@RequiredArgsConstructor
public class GitHubAccessReader {

    /** The organization roles that the organization member list the reconciliation reads contains. */
    private static final Set<String> ORGANIZATION_ROLES = Set.of("admin", "member");

    private static final Set<String> TEAM_ROLES = Set.of("member", "maintainer");

    /** An unknown role reads nothing. */
    public static final Set<String> READ_PERMISSIONS = Set.of(
            GHRepositoryPermission.READ.name(),
            GHRepositoryPermission.TRIAGE.name(),
            GHRepositoryPermission.MODERATE.name(),
            "TRIAGE_PLUS",
            GHRepositoryPermission.WRITE.name(),
            GHRepositoryPermission.MAINTAIN.name(),
            GHRepositoryPermission.ADMIN.name());

    public static String permissionName(@Nullable GHRepositoryPermission permission) {
        return permission == null ? "UNKNOWN" : permission.name();
    }

    public static String permissionName(String role) {
        return switch (role) {
            case "push" -> GHRepositoryPermission.WRITE.name();
            case "pull" -> GHRepositoryPermission.READ.name();
            default -> isBaseRole(role) ? role.toUpperCase(Locale.ROOT) : "UNKNOWN";
        };
    }

    private final GitHubCalls calls;
    private final GitHubSyncProperties syncProperties;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Account(@Nullable String login) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrganizationIdentity(@Nullable Long id, @Nullable String login) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TeamIdentity(@Nullable Long id, @Nullable String slug) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Membership(@Nullable String state, @Nullable String role) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RepositoryPermission(
            @JsonProperty("role_name") @Nullable String roleName,
            @Nullable Grantee user) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Grantee(@Nullable Map<String, Boolean> permissions) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TeamRepository(
            @JsonProperty("role_name") @Nullable String roleName,
            @Nullable Map<String, Boolean> permissions) {}

    /** The person's role in the organization, {@code admin} or {@code member}. An open invitation is not membership. */
    public Optional<String> organizationRole(long scopeId, String organization, long userId) {
        var github = GitHubReadTarget.access(calls, scopeId);
        return login(github, userId)
                .flatMap(login -> get(github, Membership.class, "/orgs/{org}/memberships/{login}", organization, login))
                .filter(membership -> "active".equals(membership.state()))
                .flatMap(membership -> Optional.ofNullable(membership.role()))
                .filter(ORGANIZATION_ROLES::contains);
    }

    /** A login can pass to another organization before its webhook arrives. */
    public boolean organizationMatches(long scopeId, String organization, long nativeId) {
        return get(GitHubReadTarget.access(calls, scopeId), OrganizationIdentity.class, "/orgs/{org}", organization)
                .filter(answered ->
                        Objects.equals(answered.id(), nativeId) && organization.equalsIgnoreCase(answered.login()))
                .isPresent();
    }

    /** A slug can be reassigned before its webhook arrives. A redirect to a renamed team is not a match. */
    public boolean teamMatches(long scopeId, String organization, String slug, long nativeId) {
        return get(
                        GitHubReadTarget.access(calls, scopeId),
                        TeamIdentity.class,
                        "/orgs/{org}/teams/{team}",
                        organization,
                        slug)
                .filter(team -> Objects.equals(team.id(), nativeId) && slug.equalsIgnoreCase(team.slug()))
                .isPresent();
    }

    /** The person's role in the team, {@code member} or {@code maintainer}. An open invitation is not membership. */
    public Optional<String> teamRole(long scopeId, String organization, String teamSlug, long userId) {
        var github = GitHubReadTarget.access(calls, scopeId);
        return login(github, userId)
                .flatMap(login -> get(
                        github,
                        Membership.class,
                        "/orgs/{org}/teams/{team}/memberships/{login}",
                        organization,
                        teamSlug,
                        login))
                .filter(membership -> "active".equals(membership.state()))
                .flatMap(membership -> Optional.ofNullable(membership.role()))
                .filter(TEAM_ROLES::contains);
    }

    /**
     * The person's role on the repository when they are one of its collaborators, as the reconciliation's collaborator
     * list counts them. The permission read alone cannot tell: it also answers for people who are not collaborators.
     */
    public Optional<String> collaboratorRole(long scopeId, String owner, String repository, long userId) {
        var github = GitHubReadTarget.access(calls, scopeId);
        Optional<String> login = login(github, userId);
        if (login.isEmpty() || !isCollaborator(github, owner, repository, login.get())) {
            return Optional.empty();
        }
        return get(
                        github,
                        RepositoryPermission.class,
                        "/repos/{owner}/{repo}/collaborators/{login}/permission",
                        owner,
                        repository,
                        login.get())
                .map(permission -> isBaseRole(permission.roleName())
                        ? Objects.requireNonNull(permission.roleName())
                        : highest(
                                permission.user() == null
                                        ? null
                                        : permission.user().permissions()));
    }

    /** The team's role on the repository when the team has access to it. */
    public Optional<String> teamRepositoryRole(
            long scopeId, String organization, String teamSlug, String owner, String repository) {
        // Without this media type GitHub answers a team with access with an empty 204.
        return answer(() -> GitHubReadTarget.access(calls, scopeId)
                        .readAs(
                                "application/vnd.github.v3.repository+json",
                                syncProperties.graphqlTimeout(),
                                TeamRepository.class,
                                "/orgs/{org}/teams/{team}/repos/{owner}/{repo}",
                                organization,
                                teamSlug,
                                owner,
                                repository))
                .map(answer -> {
                    TeamRepository body = answer.getBody();
                    if (body == null) {
                        throw new IllegalStateException(
                                "GitHub answered the team repository check without the repository");
                    }
                    return isBaseRole(body.roleName())
                            ? Objects.requireNonNull(body.roleName())
                            : highest(body.permissions());
                });
    }

    private static boolean isBaseRole(@Nullable String role) {
        return role != null && READ_PERMISSIONS.contains(role.toUpperCase(Locale.ROOT));
    }

    /** The highest base role among GitHub's permission flags, which name the base role a custom role extends. */
    private static String highest(@Nullable Map<String, Boolean> permissions) {
        Map<String, Boolean> flags = permissions == null ? Map.of() : permissions;
        if (Boolean.TRUE.equals(flags.get("admin"))) return "admin";
        if (Boolean.TRUE.equals(flags.get("maintain"))) return "maintain";
        if (Boolean.TRUE.equals(flags.get("push"))) return "write";
        if (Boolean.TRUE.equals(flags.get("moderate"))) return "moderate";
        if (Boolean.TRUE.equals(flags.get("triage_plus"))) return "triage_plus";
        if (Boolean.TRUE.equals(flags.get("triage"))) return "triage";
        return Boolean.TRUE.equals(flags.get("pull")) ? "read" : "unknown";
    }

    /** The person's current login, or empty when the account no longer exists. */
    private Optional<String> login(GitHubCalls.Access github, long userId) {
        return get(github, Account.class, "/user/{id}", userId)
                .flatMap(account -> Optional.ofNullable(account.login()));
    }

    private boolean isCollaborator(GitHubCalls.Access github, String owner, String repository, String login) {
        return answer(() -> github.read(
                        syncProperties.graphqlTimeout(),
                        Void.class,
                        "/repos/{owner}/{repo}/collaborators/{login}",
                        owner,
                        repository,
                        login))
                .filter(response -> response.getStatusCode().isSameCodeAs(HttpStatus.NO_CONTENT))
                .isPresent();
    }

    private <T> Optional<T> get(GitHubCalls.Access github, Class<T> type, String uri, Object... variables) {
        return answer(() -> github.read(syncProperties.graphqlTimeout(), type, uri, variables))
                .flatMap(answer -> Optional.ofNullable(answer.getBody()));
    }

    /** Empty when GitHub answers that there is nothing at the address. */
    private static <T> Optional<ResponseEntity<T>> answer(Supplier<ResponseEntity<T>> read) {
        try {
            return Optional.of(read.get());
        } catch (WebClientResponseException failure) {
            if (ProviderReply.classify(ProviderReply.signalOf(failure), Instant.now())
                    instanceof ProviderReply.NotFound) {
                return Optional.empty();
            }
            throw failure;
        }
    }
}
