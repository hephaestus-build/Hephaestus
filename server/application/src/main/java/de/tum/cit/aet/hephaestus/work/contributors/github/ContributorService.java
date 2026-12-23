package de.tum.cit.aet.hephaestus.work.contributors.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.contributors.ContributorDTO;
import de.tum.cit.aet.hephaestus.work.contributors.ContributorProperties;
import de.tum.cit.aet.hephaestus.work.contributors.ProjectContributors;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Service for fetching Hephaestus project contributors from GitHub.
 *
 * <p>Workspace-agnostic: This service fetches contributors to the Hephaestus project
 * itself (meta information about the application), not tenant-specific data.
 */
@Service
@WorkspaceAgnostic("Fetches Hephaestus project contributors - meta info, not tenant data")
public class ContributorService implements ProjectContributors {

    private static final Logger log = LoggerFactory.getLogger(ContributorService.class);
    private static final Duration LONGEST_READ = Duration.ofSeconds(30);

    private final GitHubCalls calls;
    private final @Nullable String githubAuthToken;

    public ContributorService(GitHubCalls calls, ContributorProperties contributorProperties) {
        this.calls = calls;
        this.githubAuthToken = contributorProperties.authToken();
    }

    /** Cached, to avoid excessive calls. */
    @Override
    @Cacheable(value = "contributors", key = "'global'")
    public List<ContributorDTO> getGlobalContributors() {
        log.info("Fetching global contributors from GitHub.");

        if (githubAuthToken == null || githubAuthToken.isBlank()) {
            log.warn("Contributor endpoint requires hephaestus.contributors.github.auth-token to be configured.");
            return new ArrayList<>();
        }

        Map<Long, ContributorDTO> uniqueContributors = new LinkedHashMap<>();
        collectContributorsForRepository(
                calls.ofToken(githubAuthToken), "hephaestus-build", "Hephaestus", uniqueContributors);
        return sortContributors(uniqueContributors);
    }

    @CacheEvict(value = "contributors", allEntries = true)
    @Scheduled(fixedRateString = "${hephaestus.cache.contributors.evict-rate:3600000}")
    public void evictContributorsCache() {}

    private void collectContributorsForRepository(
            GitHubCalls.Access github, String owner, String repo, Map<Long, ContributorDTO> accumulator) {
        try {
            var contributors = github.read(
                            LONGEST_READ,
                            ContributorDTO.GitHubContributorResponse[].class,
                            "/repos/{owner}/{repo}/contributors?per_page=100",
                            owner,
                            repo)
                    .getBody();

            if (contributors != null) {
                for (var contributor : contributors) {
                    safelyAddContributor(github, contributor, accumulator);
                }
            }
        } catch (WebClientResponseException | ProviderReply.ThrottleException e) {
            log.warn("GitHub refused the contributors of repository {}/{}", owner, repo, e);
        }
    }

    private static final Set<String> EXCLUDED_LOGINS =
            Set.of("semantic-release-bot", "dependabot[bot]", "github-actions[bot]", "renovate[bot]");

    private void safelyAddContributor(
            GitHubCalls.Access github,
            ContributorDTO.GitHubContributorResponse contributor,
            Map<Long, ContributorDTO> accumulator) {
        try {
            String login = contributor.login();
            if (login != null && EXCLUDED_LOGINS.contains(login.toLowerCase(Locale.ROOT))) {
                log.debug("Skipping an excluded bot contributor: githubUserId={}", contributor.id());
                return;
            }

            // Fetch full user details to get the name
            String fullName = fetchUserFullName(github, login, contributor.id());
            ContributorDTO dto = contributor.toContributorDTO(fullName);
            accumulator.putIfAbsent(dto.id(), dto);
        } catch (IllegalArgumentException e) {
            log.error("Failed to convert contributor to DTO", e);
        }
    }

    private @Nullable String fetchUserFullName(
            GitHubCalls.Access github, @Nullable String login, @Nullable Long githubUserId) {
        if (login == null) {
            return null;
        }
        try {
            var user = github.read(LONGEST_READ, GitHubUserResponse.class, "/users/{login}", login)
                    .getBody();
            return user != null ? user.name() : null;
        } catch (WebClientResponseException | ProviderReply.ThrottleException e) {
            log.debug(
                    "GitHub refused the full name: githubUserId={}, errorType={}",
                    githubUserId,
                    e.getClass().getSimpleName());
            return null;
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
