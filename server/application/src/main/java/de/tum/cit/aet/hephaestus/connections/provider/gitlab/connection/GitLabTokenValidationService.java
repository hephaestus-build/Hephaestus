package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationResponseDTO;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pre-creation validation service for GitLab workspace setup.
 *
 * <p>Validates PATs and lists accessible groups and a group's projects, <b>before</b> a workspace entity exists.
 * {@link GitLabTokenCheck} confirms what the person then chose. Every request goes to the default
 * instance with the PAT from the request body. This service is always available (not gated by {@code hephaestus.integration.gitlab.enabled})
 * because it serves the workspace creation wizard, not sync operations.
 *
 * @see ScmServerEndpointPolicy for SSRF protection on user-provided server URLs
 */
@Service
@WorkspaceAgnostic("Checks a GitLab token against GitLab before a workspace exists, and reads no workspace data")
public class GitLabTokenValidationService {

    private static final Logger log = LoggerFactory.getLogger(GitLabTokenValidationService.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final int ITEMS_PER_PAGE = 100;
    static final String NEXT_PAGE_HEADER = "X-Next-Page";
    private static final String AUTH_LOST =
            "GitLab does not accept this token. Check that you copied all of it and that it has not expired, then try again.";
    private static final String FORBIDDEN =
            "This token does not have enough rights in GitLab. Create a token with the api scope, then try again.";
    private static final String TOKEN_UNCHECKED = "GitLab did not answer the token check. Try again in a moment.";
    private static final String GROUPS_UNAVAILABLE =
            "GitLab did not return the groups for this token. Try again in a moment.";
    private static final String PROJECTS_UNAVAILABLE =
            "GitLab did not return the projects of this group. Try again in a moment.";

    private static final Listing<GitLabGroupListItem> GROUPS = new Listing<>(
            "/api/v4/groups?min_access_level=10&order_by=name&sort=asc",
            Map.of(),
            GitLabGroupListItem.class,
            GROUPS_UNAVAILABLE,
            null);

    /** The group's own and its subgroups' projects, without those only shared into it. */
    private static final String GROUP_PROJECTS_PATH = "/api/v4/groups/{group}/projects?include_subgroups=true"
            + "&with_shared=false&simple=true&order_by=path&sort=asc";

    private final ScmServerEndpointPolicy endpoints;
    private final ConfiguredGitLabInstance instance;

    public GitLabTokenValidationService(ScmServerEndpointPolicy endpoints, ConfiguredGitLabInstance instance) {
        this.endpoints = endpoints;
        this.instance = instance;
    }

    /**
     * The user that GitLab names for a token.
     *
     * @param serverUrl the default GitLab instance, or null for it
     * @throws ErrorResponseException as {@link #refusal} says
     */
    public GitLabTokenValidationResponseDTO validateToken(String token, @Nullable String serverUrl) {
        String resolvedUrl = instance.require(serverUrl);
        @Nullable GitLabUserResponse user;
        try {
            user = endpoints
                    .clientFor(resolvedUrl)
                    .get()
                    .uri(resolvedUrl + "/api/v4/user")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .bodyToMono(GitLabUserResponse.class)
                    .block(REQUEST_TIMEOUT);
        } catch (RuntimeException e) {
            throw refusal(e, TOKEN_UNCHECKED, null);
        }
        if (user == null || user.id() == null || user.username() == null) {
            throw unavailable(TOKEN_UNCHECKED, null);
        }
        return new GitLabTokenValidationResponseDTO(user.username(), user.id());
    }

    /**
     * One page of the groups that the user of the PAT is a member of, ordered by name.
     *
     * @throws ErrorResponseException as {@link #read} says
     */
    public CursorPageDTO<GitLabGroupDTO> listAccessibleGroups(
            String token, @Nullable String serverUrl, @Nullable String cursor, @Nullable String search) {
        CursorPageDTO<GitLabGroupListItem> page = read(GROUPS, instance.require(serverUrl), token, cursor, search);
        List<GitLabGroupDTO> groups = new ArrayList<>();
        for (GitLabGroupListItem item : page.content()) {
            Long id = item.id();
            String fullPath = item.fullPath();
            String name = item.name();
            if (id == null || id <= 0 || fullPath == null || fullPath.isBlank()) {
                throw unavailable(GROUPS_UNAVAILABLE, null);
            }
            groups.add(new GitLabGroupDTO(
                    id,
                    name != null && !name.isBlank() ? name : fullPath,
                    fullPath,
                    item.avatarUrl(),
                    item.webUrl(),
                    item.visibility()));
        }
        return new CursorPageDTO<>(groups, page.nextCursor());
    }

    /**
     * One page of the projects in {@code groupFullPath} and its subgroups that the PAT can read. Projects that are only
     * shared into the group are left out. Nothing is stored; workspace creation checks a chosen project again.
     *
     * @throws ErrorResponseException 400 without a group, else as {@link #read} says
     */
    public CursorPageDTO<GitLabProjectDTO> listGroupProjects(
            String token,
            @Nullable String serverUrl,
            @Nullable String groupFullPath,
            @Nullable String cursor,
            @Nullable String search) {
        String resolvedUrl = instance.require(serverUrl);
        if (groupFullPath == null || groupFullPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a group to list its projects.");
        }
        String group = groupFullPath.trim();
        var listing = new Listing<>(
                GROUP_PROJECTS_PATH,
                Map.of("group", group),
                GitLabProjectItem.class,
                PROJECTS_UNAVAILABLE,
                "Group " + group + " was not found, or this token cannot read it.");
        CursorPageDTO<GitLabProjectItem> page = read(listing, resolvedUrl, token, cursor, search);
        List<GitLabProjectDTO> projects = new ArrayList<>();
        for (GitLabProjectItem item : page.content()) {
            Long id = item.id();
            String fullPath = item.pathWithNamespace();
            String name = item.name();
            if (id == null || id <= 0 || fullPath == null || fullPath.isBlank()) {
                throw unavailable(PROJECTS_UNAVAILABLE, null);
            }
            if (!isInside(group, fullPath)) continue;
            projects.add(new GitLabProjectDTO(
                    id, name != null && !name.isBlank() ? name : fullPath, fullPath, item.webUrl()));
        }
        return new CursorPageDTO<>(projects, page.nextCursor());
    }

    /**
     * One page of a list as GitLab returns it.
     *
     * @throws ErrorResponseException 400 for a cursor that names no page, 502 when GitLab does not say whether more
     *     pages follow, else as {@link #refusal} says
     */
    private <T> CursorPageDTO<T> read(
            Listing<T> listing, String serverUrl, String token, @Nullable String cursor, @Nullable String search) {
        int page = pageOf(cursor);
        Map<String, Object> variables = new HashMap<>(listing.variables());
        variables.put("perPage", ITEMS_PER_PAGE);
        variables.put("page", page);
        String uri = serverUrl + listing.path() + "&per_page={perPage}&page={page}";
        if (search != null && !search.isBlank()) {
            variables.put("search", search.trim());
            uri += "&search={search}";
        }

        @Nullable ResponseEntity<List<T>> response;
        try {
            response = endpoints
                    .clientFor(serverUrl)
                    .get()
                    .uri(uri, variables)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .toEntityList(listing.item())
                    .block(REQUEST_TIMEOUT);
        } catch (RuntimeException e) {
            throw refusal(e, listing.unavailable(), listing.notFound());
        }

        @Nullable List<T> items = response == null ? null : response.getBody();
        // Only GitLab's next-page header proves whether the listing ends here.
        @Nullable String next = response == null ? null : response.getHeaders().getFirst(NEXT_PAGE_HEADER);
        if (items == null || next == null) {
            log.warn("GitLab returned an incomplete page: serverUrl={}, path={}", serverUrl, listing.path());
            throw unavailable(listing.unavailable(), null);
        }
        if (next.isBlank()) return new CursorPageDTO<>(items, null);
        try {
            int nextPage = Integer.parseInt(next.trim());
            if (nextPage > page) return new CursorPageDTO<>(items, Integer.toString(nextPage));
        } catch (NumberFormatException e) {
            throw unavailable(listing.unavailable(), e);
        }
        throw unavailable(listing.unavailable(), null);
    }

    /** GitLab numbers its pages from 1, and that number is the cursor. */
    private static int pageOf(@Nullable String cursor) {
        if (cursor == null) {
            return 1;
        }
        try {
            int page = Integer.parseInt(cursor);
            if (page >= 1) {
                return page;
            }
        } catch (NumberFormatException e) {
            throw invalidCursor(e);
        }
        throw invalidCursor(null);
    }

    private static ResponseStatusException invalidCursor(@Nullable Throwable cause) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "The cursor is not valid.", cause);
    }

    private static ResponseStatusException unavailable(String sentence, @Nullable Throwable cause) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, sentence, cause);
    }

    /**
     * What the setup page learns from a request that GitLab refused or did not complete: 422 for a token or a resource
     * that GitLab refuses, 503 with {@code Retry-After} while GitLab limits requests, 502 for everything else.
     *
     * @param unavailable the sentence for a request without a usable answer
     * @param notFound the sentence for a resource that GitLab does not find, or null if the request names none
     */
    private static ErrorResponseException refusal(
            RuntimeException failure, String unavailable, @Nullable String notFound) {
        WebClientResponseException response = ProviderReply.refusalOf(failure);
        Instant now = Instant.now();
        ProviderReply reply = response == null
                ? new ProviderReply.Failed(failure.getClass().getSimpleName())
                : ProviderReply.classify(ProviderReply.signalOf(response), now);
        return switch (reply) {
            case ProviderReply.AuthLost _ ->
                new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, AUTH_LOST, failure);
            case ProviderReply.Forbidden _ ->
                new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, FORBIDDEN, failure);
            case ProviderReply.NotFound _
            when notFound != null -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, notFound, failure);
            case ProviderReply.Throttled limit -> throttled(limit, now, failure);
            default -> {
                log.warn(
                        "GitLab gave no usable answer to a setup request: reply={}, cause={}",
                        reply,
                        failure.getClass().getSimpleName());
                yield unavailable(unavailable, failure);
            }
        };
    }

    private static ErrorResponseException throttled(
            ProviderReply.Throttled limit, Instant now, RuntimeException failure) {
        // Not a ResponseStatusException: its headers are read-only.
        var refused = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE, failure);
        refused.setDetail("GitLab limits requests at the moment. Try again " + limit.waitInWords(now) + ".");
        refused.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(limit.waitSeconds(now)));
        return refused;
    }

    /** Whether {@code path} lies strictly below {@code group}. GitLab paths compare case-insensitively. */
    static boolean isInside(String group, String path) {
        return path.toLowerCase(Locale.ROOT).startsWith(group.toLowerCase(Locale.ROOT) + "/");
    }

    /**
     * One paged list of GitLab.
     *
     * @param path the path with its fixed query, without the page and the search
     * @param unavailable the sentence for a request without a usable answer
     * @param notFound the sentence for a resource in the path that GitLab does not find, or null if the path names none
     */
    private record Listing<T>(
            String path,
            Map<String, Object> variables,
            Class<T> item,
            String unavailable,
            @Nullable String notFound) {}

    // GitLab REST API Response Records

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabUserResponse(
            @Nullable Long id,
            @Nullable String username,
            @Nullable String name,
            @JsonProperty("avatar_url") @Nullable String avatarUrl,
            @JsonProperty("web_url") @Nullable String webUrl) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabGroupResponse(
            Long id,
            String name,
            @JsonProperty("full_path") String fullPath,
            @JsonProperty("avatar_url") @Nullable String avatarUrl,
            @JsonProperty("web_url") @Nullable String webUrl) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabProjectItem(
            @Nullable Long id,
            @Nullable String name,
            @JsonProperty("path_with_namespace") @Nullable String pathWithNamespace,
            @JsonProperty("web_url") @Nullable String webUrl) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GitLabGroupListItem(
            @Nullable Long id,
            @Nullable String name,
            @JsonProperty("full_path") @Nullable String fullPath,
            @JsonProperty("avatar_url") @Nullable String avatarUrl,
            @JsonProperty("web_url") @Nullable String webUrl,
            @Nullable String visibility) {}
}
