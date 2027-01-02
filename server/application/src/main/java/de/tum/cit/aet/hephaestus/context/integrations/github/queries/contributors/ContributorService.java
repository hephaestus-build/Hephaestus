package de.tum.cit.aet.hephaestus.context.integrations.github.queries.contributors;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.queries.ContributorDTO;
import de.tum.cit.aet.hephaestus.context.queries.ProjectContributors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.cache.CacheLoads;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Service for fetching Hephaestus project contributors from GitHub.
 *
 * <p>Workspace-agnostic: This service fetches contributors to the Hephaestus project
 * itself (meta information about the application), not tenant-specific data.
 */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Fetches Hephaestus project contributors - meta info, not tenant data")
public class ContributorService implements ProjectContributors {

    private static final Logger log = LoggerFactory.getLogger(ContributorService.class);
    /** For the list and all names together. A visitor of the page waits for them. */
    private static final Duration LONGEST = Duration.ofSeconds(30);

    private static final String OWNER = "hephaestus-build";
    private static final String REPOSITORY = "Hephaestus";

    private static final Duration COMPLETE_STAYS = Duration.ofHours(1);
    private static final Duration INCOMPLETE_STAYS = Duration.ofMinutes(1);

    private final GitHubCalls calls;
    private final Clock clock;
    private final AsyncCache<String, Page> pages;
    private volatile @Nullable List<ContributorDTO> lastComplete;

    public ContributorService(GitHubCalls calls, Clock clock) {
        this.calls = calls;
        this.clock = clock;
        this.pages = Caffeine.newBuilder()
                .ticker(() -> ChronoUnit.NANOS.between(Instant.EPOCH, clock.instant()))
                .expireAfter(
                        Expiry.<String, Page>creating((_, page) -> page.complete() ? COMPLETE_STAYS : INCOMPLETE_STAYS))
                .buildAsync();
    }

    /**
     * What visitors see: without a list, the page says that it could not load. It is not complete when GitHub left the
     * list or a name without an answer.
     */
    private record Page(@Nullable List<ContributorDTO> contributors, boolean complete) {}

    /**
     * One visitor loads the page and the others wait for it. The load does not throw, because the visitors who wait for
     * a load that fails would load one after another, each for the longest time.
     *
     * @throws ResponseStatusException if GitHub gave no list and this server has no earlier one
     */
    @Override
    public List<ContributorDTO> getGlobalContributors() {
        List<ContributorDTO> contributors;
        try {
            contributors = CacheLoads.get(
                            pages, REPOSITORY, this::load, clock.instant().plus(LONGEST))
                    .contributors();
        } catch (IllegalStateException e) {
            log.warn("The contributors that another visitor asked for did not come in time", e);
            contributors = lastComplete;
        }
        if (contributors == null)
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not load the contributor list. Try again in a minute.");
        return contributors;
    }

    /** The last complete list goes before one that lacks names, and before none. */
    private Page load(String repository) {
        var page = ask(repository);
        if (page.complete()) lastComplete = page.contributors();
        else if (lastComplete != null) return new Page(lastComplete, false);
        return page;
    }

    private Page ask(String repository) {
        log.info("Fetching global contributors from GitHub.");
        Instant end = clock.instant().plus(LONGEST);

        var github = calls.ofThisServer();
        if (github.isEmpty()) {
            log.warn("Contributor endpoint requires hephaestus.contributors.github.token to be configured.");
            return new Page(List.of(), true);
        }

        Map<Long, ContributorDTO> uniqueContributors = new LinkedHashMap<>();
        var names = new Names(github.get(), clock, end);
        try {
            var contributors = github.get()
                    .read(
                            LONGEST,
                            GitHubContributorResponse[].class,
                            "/repos/{owner}/{repo}/contributors?per_page=100",
                            OWNER,
                            repository)
                    .getBody();
            if (contributors == null) return new Page(null, false);
            for (var contributor : contributors) {
                safelyAddContributor(names, contributor, uniqueContributors);
            }
        } catch (RuntimeException e) {
            log.warn("GitHub did not answer for the contributors of repository {}/{}", OWNER, repository, e);
            return new Page(null, false);
        }
        return new Page(sortContributors(uniqueContributors), names.complete);
    }

    private static final Set<String> EXCLUDED_LOGINS =
            Set.of("semantic-release-bot", "dependabot[bot]", "github-actions[bot]", "renovate[bot]");

    private void safelyAddContributor(
            Names names, GitHubContributorResponse contributor, Map<Long, ContributorDTO> accumulator) {
        try {
            String login = contributor.login();
            if (login != null && EXCLUDED_LOGINS.contains(login.toLowerCase(Locale.ROOT))) {
                log.debug("Skipping an excluded bot contributor: githubUserId={}", contributor.id());
                return;
            }

            // Fetch full user details to get the name
            String fullName = names.of(login, contributor.id());
            ContributorDTO dto = contributor.toContributorDTO(fullName);
            accumulator.putIfAbsent(dto.id(), dto);
        } catch (IllegalArgumentException e) {
            log.error("Failed to convert contributor to DTO", e);
        }
    }

    /**
     * The full names, one read for each. The page is right without them, so after the first read that GitHub does not
     * answer, and after the end time, the other people keep their login only.
     */
    private static final class Names {
        private final GitHubCalls.Access github;
        private final Clock clock;
        private final Instant end;
        private boolean complete = true;

        private Names(GitHubCalls.Access github, Clock clock, Instant end) {
            this.github = github;
            this.clock = clock;
            this.end = end;
        }

        private @Nullable String of(@Nullable String login, @Nullable Long githubUserId) {
            if (login == null || !complete) return null;
            Duration left = Duration.between(clock.instant(), end);
            if (!left.isPositive()) {
                complete = false;
                return null;
            }
            try {
                var user = github.read(left, GitHubUserResponse.class, "/users/{login}", login)
                        .getBody();
                return user != null ? user.name() : null;
            } catch (RuntimeException e) {
                if (e instanceof WebClientResponseException refusal
                        && ProviderReply.classify(ProviderReply.signalOf(refusal), clock.instant())
                                instanceof ProviderReply.NotFound) {
                    log.debug("GitHub has no user for a contributor: githubUserId={}", githubUserId);
                    return null;
                }
                complete = false;
                log.warn(
                        "GitHub did not answer for a full name, so the other names are left out: githubUserId={}, errorType={}",
                        githubUserId,
                        e.getClass().getSimpleName());
                return null;
            }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GitHubContributorResponse(
            @JsonProperty("id") Long id,
            @JsonProperty("login") String login,
            @JsonProperty("avatar_url") String avatarUrl,
            @JsonProperty("html_url") String htmlUrl,
            @JsonProperty("contributions") int contributions) {
        /**
         * Converts to ContributorDTO with full name from user API.
         * Falls back to login if name is not available.
         */
        ContributorDTO toContributorDTO(@Nullable String fullName) {
            return new ContributorDTO(
                    id,
                    login,
                    fullName != null && !fullName.isBlank() ? fullName : login,
                    avatarUrl,
                    htmlUrl,
                    contributions);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GitHubUserResponse(
            @JsonProperty("login") @Nullable String login,
            @JsonProperty("name") @Nullable String name) {}

    private List<ContributorDTO> sortContributors(Map<Long, ContributorDTO> uniqueContributors) {
        if (uniqueContributors.isEmpty()) {
            return List.of();
        }

        return uniqueContributors.values().stream()
                .sorted(Comparator.comparingInt(ContributorDTO::contributions).reversed())
                .toList();
    }
}
