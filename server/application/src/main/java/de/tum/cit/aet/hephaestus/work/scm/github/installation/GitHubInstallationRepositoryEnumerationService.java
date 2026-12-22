package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.InstallationRepositoryEnumerator;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Enumerates repositories accessible to a GitHub App installation so we can backfill monitors.
 * <p>
 * <b>Why REST API instead of GraphQL:</b>
 * GitHub's GraphQL API does not expose an endpoint to list installation repositories.
 * The only way to enumerate repositories accessible to a GitHub App installation is via
 * the REST API endpoint {@code GET /installation/repositories}. This is a GitHub API limitation,
 * not a design choice.
 * <p>
 * Similarly, installation token minting ({@code POST /app/installations/{id}/access_tokens})
 * is REST-only. These are the only REST endpoints in the work.scm layer.
 *
 * @see <a href="https://docs.github.com/en/rest/apps/installations#list-repositories-accessible-to-the-app-installation">GitHub REST API - List installation repositories</a>
 */
@Service
@Order(0)
@WorkspaceAgnostic(
        "Lists what a GitHub App installation reaches on GitHub; the caller assigns each repository to its workspace")
public class GitHubInstallationRepositoryEnumerationService implements InstallationRepositoryEnumerator {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRepositoryEnumerationService.class);
    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024; // 16MB for large repo lists

    private final GitHubInstallationTokens installationTokens;
    private final WebClient webClient;

    public GitHubInstallationRepositoryEnumerationService(
            GitHubInstallationTokens installationTokens, WebClient.Builder webClients) {
        this.installationTokens = installationTokens;

        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(config -> config.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE))
                .build();

        this.webClient = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl(GitHubRestApi.BASE_URL)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(GitHubRestApi::setVersion)
                .exchangeStrategies(strategies)
                .build();
    }

    // Pattern to extract URLs from Link header: <url>; rel="next"
    private static final Pattern LINK_NEXT_PATTERN = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /**
     * Return the repository snapshot only after the listing reaches its last page and the distinct
     * repository count agrees with the total on every page. An incomplete listing returns an empty list.
     */
    @Override
    public List<InstallationRepository> enumerate(long installationId) {
        if (!installationTokens.isAppConfigured()) {
            log.warn("Skipped installation enumeration: reason=missingCredentials, installationId={}", installationId);
            return List.of();
        }

        try {
            String installationToken = installationTokens.installationToken(installationId);
            Map<Long, InstallationRepository> repositoriesById = new LinkedHashMap<>();
            String nextUrl = GitHubRestApi.BASE_URL + "/installation/repositories?per_page=100";
            int totalCount = -1;
            int pageCount = 0;

            while (nextUrl != null) {
                pageCount++;
                final String currentUrl = nextUrl;

                ResponseEntity<InstallationRepositoriesResponse> responseEntity = webClient
                        .get()
                        .uri(currentUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationToken)
                        .retrieve()
                        .toEntity(InstallationRepositoriesResponse.class)
                        .block(WebClientConnectors.READ_TIMEOUT);

                if (responseEntity == null || responseEntity.getBody() == null) {
                    log.warn("Received empty response: installationId={}, pageNumber={}", installationId, pageCount);
                    return List.of();
                }

                InstallationRepositoriesResponse response = responseEntity.getBody();
                var pageTotalCount = response.totalCount();
                var repositories = response.repositories();
                if (pageTotalCount == null || pageTotalCount < 0 || repositories == null) {
                    log.warn(
                            "Received incomplete repository page: installationId={}, pageNumber={}",
                            installationId,
                            pageCount);
                    return List.of();
                }
                if (pageCount == 1) {
                    totalCount = pageTotalCount;
                } else if (pageTotalCount != totalCount) {
                    log.warn(
                            "Installation repository total changed: installationId={}, pageNumber={}, expected={}, actual={}",
                            installationId,
                            pageCount,
                            totalCount,
                            pageTotalCount);
                    return List.of();
                }

                for (var repository : repositories) {
                    if (repository == null
                            || repository.id() <= 0
                            || repository.fullName() == null
                            || repository.fullName().isBlank()
                            || repository.name() == null
                            || repository.name().isBlank()) {
                        log.warn(
                                "Received invalid installation repository: installationId={}, pageNumber={}",
                                installationId,
                                pageCount);
                        return List.of();
                    }
                    repositoriesById.putIfAbsent(
                            repository.id(),
                            new InstallationRepository(
                                    repository.id(), repository.fullName(), repository.name(), repository.isPrivate()));
                }
                nextUrl = parseLinkHeaderForNext(responseEntity.getHeaders());
            }

            if (repositoriesById.size() != totalCount) {
                log.warn(
                        "Installation repository count differs from total: installationId={}, repoCount={}, totalReported={}",
                        installationId,
                        repositoriesById.size(),
                        totalCount);
                return List.of();
            }

            log.info(
                    "Enumerated installation repositories: installationId={}, repoCount={}, totalReported={}, pageCount={}",
                    installationId,
                    repositoriesById.size(),
                    totalCount,
                    pageCount);

            return List.copyOf(repositoriesById.values());
        } catch (Exception e) {
            log.warn("Failed to enumerate installation repositories: installationId={}", installationId, e);
            return List.of();
        }
    }

    /**
     * Parse the Link header to extract the "next" page URL.
     * GitHub Link header format: {@code <url>; rel="next", <url>; rel="last"}
     */
    private static @Nullable String parseLinkHeaderForNext(HttpHeaders headers) {
        for (String linkHeader : headers.getOrEmpty(HttpHeaders.LINK)) {
            Matcher matcher = LINK_NEXT_PATTERN.matcher(linkHeader);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return null;
    }

    // DTOs for GitHub REST API response
    private record InstallationRepositoriesResponse(
            @JsonProperty("total_count") @Nullable Integer totalCount,
            @JsonProperty("repositories") @Nullable List<@Nullable RepositoryDto> repositories) {}

    private record RepositoryDto(
            long id,
            @Nullable String name,
            @JsonProperty("full_name") @Nullable String fullName,
            @JsonProperty("private") boolean isPrivate) {}
}
