package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGroupProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pre-creation validation service for GitLab workspace setup.
 *
 * <p>Validates PATs and lists accessible groups and a group's projects, <b>before</b> a workspace entity exists.
 * {@link GitLabTokenCheck} confirms what the person then chose. Every request goes to a declared
 * server with the PAT from the request body. While GitLab is off on this server, {@link GitLabServers} refuses each request before it is sent.
 */
@Service
@WorkspaceAgnostic("Checks a GitLab token against GitLab before a workspace exists, and reads no workspace data")
public class GitLabTokenValidationService implements GitLabGroupProjects {

    private static final Logger log = LoggerFactory.getLogger(GitLabTokenValidationService.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    static final String NEXT_PAGE_HEADER = "X-Next-Page";
    private static final String AUTH_LOST =
            "GitLab does not accept this token. Check that you copied all of it and that it has not expired, then try again.";
    private static final String CONNECTION_REFUSED =
            "GitLab does not accept the token of this connection anymore. Connect GitLab with a new token.";
    static final String FORBIDDEN =
            "This token does not have enough rights in GitLab. Create a token with the api scope, then try again.";
    private static final String TOKEN_UNCHECKED = "GitLab did not answer the token check. Try again in a moment.";
    private static final String GROUPS_UNAVAILABLE =
            "GitLab did not return the groups for this token. Try again in a moment.";
    private static final String PROJECTS_UNAVAILABLE =
            "GitLab did not return the projects of this group. Try again in a moment.";

    private static final Listing<GitLabGroupListItem> GROUPS = new Listing<>(
            "/groups?min_access_level=10&order_by=name&sort=asc",
            List.of(),
            new ParameterizedTypeReference<>() {},
            GROUPS_UNAVAILABLE,
            null);

    /** The group's own and its subgroups' projects, without those only shared into it. */
    private static final String GROUP_PROJECTS_PATH =
            "/groups/{group}/projects?include_subgroups=true" + "&with_shared=false&simple=true&order_by=path&sort=asc";

    private final GitLabClient gitlab;
    private final GitLabServers servers;

    public GitLabTokenValidationService(GitLabClient gitlab, GitLabServers servers) {
        this.gitlab = gitlab;
        this.servers = servers;
    }

    /**
     * The user that GitLab names for a token that may write.
     *
     * @param serverUrl a declared GitLab server, or null for the default one
     * @throws ErrorResponseException 422 for a token without the {@code api} scope, else as {@link #refusal} says
     */
    public GitLabTokenValidationResponseDTO validateToken(String token, @Nullable String serverUrl) {
        String resolvedUrl = servers.require(serverUrl);
        @Nullable GitLabUserResponse user;
        boolean readOnly;
        try {
            var access = gitlab.ofToken(resolvedUrl, token);
            user = access.read(REQUEST_TIMEOUT, GitLabUserResponse.class, "/user")
                    .getBody();
            readOnly = GitLabTokenCheck.lacksTheWriteScope(access);
        } catch (RuntimeException e) {
            throw refusal(e, TOKEN_UNCHECKED, null, AUTH_LOST);
        }
        if (user == null || user.id() == null || user.username() == null) {
            throw unavailable(TOKEN_UNCHECKED, null);
        }
        if (readOnly) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, FORBIDDEN);
        return new GitLabTokenValidationResponseDTO(user.username(), user.id());
    }

    /**
     * One page of the groups that the user of the PAT is a member of, ordered by name.
     *
     * @throws ErrorResponseException as {@link #read} says
     */
    public CursorPageDTO<GitLabGroupDTO> listAccessibleGroups(
            String token, @Nullable String serverUrl, @Nullable String cursor, @Nullable String search) {
        CursorPageDTO<GitLabGroupListItem> page =
                read(GROUPS, gitlab.ofToken(servers.require(serverUrl), token), AUTH_LOST, cursor, search);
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
        String resolvedUrl = servers.require(serverUrl);
        if (groupFullPath == null || groupFullPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a group to list its projects.");
        }
        return listGroupProjects(gitlab.ofToken(resolvedUrl, token), groupFullPath.trim(), AUTH_LOST, cursor, search);
    }

    /** The same page through a stored connection. */
    @Override
    public CursorPageDTO<GroupProject> listGroupProjects(
            GitLabCalls.Access connection, String groupFullPath, @Nullable String cursor, @Nullable String search) {
        var page = listGroupProjects(connection, groupFullPath, CONNECTION_REFUSED, cursor, search);
        return new CursorPageDTO<>(
                page.content().stream()
                        .map(project -> new GroupProject(project.id(), project.fullPath()))
                        .toList(),
                page.nextCursor());
    }

    private CursorPageDTO<GitLabProjectDTO> listGroupProjects(
            GitLabCalls.Access access,
            String group,
            String authLost,
            @Nullable String cursor,
            @Nullable String search) {
        var listing = new Listing<GitLabProjectItem>(
                GROUP_PROJECTS_PATH,
                List.of(group),
                new ParameterizedTypeReference<>() {},
                PROJECTS_UNAVAILABLE,
                "Group " + group + " was not found, or this token cannot read it.");
        CursorPageDTO<GitLabProjectItem> page = read(listing, access, authLost, cursor, search);
        List<GitLabProjectDTO> projects = new ArrayList<>();
        for (GitLabProjectItem item : page.content()) {
            Long id = item.id();
            String fullPath = item.pathWithNamespace();
            String name = item.name();
            if (id == null || id <= 0 || fullPath == null || fullPath.isBlank()) {
                throw unavailable(PROJECTS_UNAVAILABLE, null);
            }
            if (!GitLabGroupProjects.isInside(group, fullPath)) continue;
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
            Listing<T> listing,
            GitLabCalls.Access access,
            String authLost,
            @Nullable String cursor,
            @Nullable String search) {
        int page = pageOf(cursor);
        List<Object> variables = new ArrayList<>(listing.variables());
        variables.add(page);
        String uri = listing.path() + "&per_page=100&page={page}";
        if (search != null && !search.isBlank()) {
            variables.add(search.trim());
            uri += "&search={search}";
        }

        ResponseEntity<List<T>> response;
        try {
            response = access.read(REQUEST_TIMEOUT, listing.page(), uri, variables.toArray());
        } catch (RuntimeException e) {
            throw refusal(e, listing.unavailable(), listing.notFound(), authLost);
        }

        @Nullable List<T> items = response.getBody();
        // Only GitLab's next-page header proves whether the listing ends here.
        @Nullable String next = response.getHeaders().getFirst(NEXT_PAGE_HEADER);
        if (items == null || next == null) {
            log.warn("GitLab returned an incomplete page: serverUrl={}, path={}", access.serverUrl(), listing.path());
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
     * @param authLost the sentence for a token that GitLab does not accept
     */
    private static ErrorResponseException refusal(
            RuntimeException failure, String unavailable, @Nullable String notFound, String authLost) {
        Instant now = Instant.now();
        ProviderReply reply = GitLabTokenCheck.replyTo(failure);
        return switch (reply) {
            case ProviderReply.AuthLost _ ->
                new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, authLost, failure);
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

    /**
     * One paged list of GitLab.
     *
     * @param path the path with its fixed query, without the page and the search
     * @param unavailable the sentence for a request without a usable answer
     * @param notFound the sentence for a resource in the path that GitLab does not find, or null if the path names none
     */
    private record Listing<T>(
            String path,
            List<Object> variables,
            ParameterizedTypeReference<List<T>> page,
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
    record GitLabTokenResponse(@Nullable List<String> scopes) {}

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
