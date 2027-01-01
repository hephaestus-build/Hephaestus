package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubUserTokens;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * GitHub as the person who just authorized the GitHub App: exchanges the code GitHub returns when an installation
 * requests user authorization, then reads what that person can reach. The user access token exists only for the
 * duration of one connect; it is never stored or logged.
 *
 * @see <a href="https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app">Generating a user access token for a GitHub App</a>
 * @see <a href="https://docs.github.com/en/rest/apps/installations#list-app-installations-accessible-to-the-user-access-token">List app installations accessible to the user access token</a>
 */
@Component
@ConditionalOnServerRole
public class GitHubAppUserAuthorizationClient {

    private static final int PAGE_SIZE = 100;

    private final GitHubUserTokens tokens;
    private final GitHubClient calls;

    public GitHubAppUserAuthorizationClient(GitHubUserTokens tokens, GitHubClient calls) {
        this.tokens = tokens;
        this.calls = calls;
    }

    /** Whether the App's client credentials are configured, without which no code can be exchanged. */
    public boolean isConfigured() {
        return tokens.isConfigured();
    }

    /**
     * Exchanges an authorization {@code code} for a user access token. GitHub answers a bad or reused code with
     * {@code 200} and an {@code error} member, so a missing token is the failure signal.
     *
     * @throws GitHubUserAuthorizationException when the credentials are missing, GitHub is unreachable, or it refuses
     */
    public String exchangeCode(String code) {
        if (!isConfigured()) {
            throw new GitHubUserAuthorizationException("GitHub App client credentials are not configured");
        }
        GitHubUserTokens.@Nullable Answer response;
        try {
            response = tokens.exchange(code);
        } catch (RuntimeException e) {
            throw new GitHubUserAuthorizationException("GitHub did not complete the code exchange", e);
        }
        if (response == null
                || response.accessToken() == null
                || response.accessToken().isBlank()) {
            String error = response == null || response.error() == null ? "no access token" : response.error();
            throw new GitHubUserAuthorizationException("GitHub refused the code exchange: " + error);
        }
        return response.accessToken();
    }

    /** Installation {@code installationId} of this App, if the token's user can access it. */
    public Optional<UserInstallation> findAccessibleInstallation(String userToken, long installationId) {
        for (int page = 1; ; page++) {
            InstallationsPage body = get(
                    userToken,
                    "/user/installations?per_page={size}&page={page}",
                    InstallationsPage.class,
                    PAGE_SIZE,
                    page);
            List<UserInstallation> installations = body.installations() == null ? List.of() : body.installations();
            Optional<UserInstallation> match = installations.stream()
                    .filter(installation -> installation.id() == installationId)
                    .findFirst();
            if (match.isPresent() || installations.size() < PAGE_SIZE) {
                return match;
            }
        }
    }

    /** The id of the token's user. */
    public long userId(String userToken) {
        return get(userToken, "/user", User.class).id();
    }

    /**
     * Whether the token's user is an active owner of organization {@code login}. GitHub answers {@code 404} to a
     * non-member and {@code 403} when the organization blocks the App; neither is an owner.
     */
    public boolean ownsOrganization(String userToken, String login) {
        Membership membership;
        try {
            membership = get(userToken, "/user/memberships/orgs/{org}", Membership.class, login);
        } catch (GitHubUserAuthorizationException e) {
            if (e.getCause() instanceof WebClientResponseException.NotFound
                    || e.getCause() instanceof WebClientResponseException.Forbidden) {
                return false;
            }
            throw e;
        }
        return "admin".equals(membership.role()) && "active".equals(membership.state());
    }

    private <T> T get(String userToken, String uri, Class<T> type, Object... variables) {
        T body;
        try {
            body = calls.ofToken(userToken)
                    .read(WebClientConnectors.READ_TIMEOUT, type, uri, variables)
                    .getBody();
        } catch (RuntimeException e) {
            throw new GitHubUserAuthorizationException("GitHub did not answer GET " + uri, e);
        }
        if (body == null) {
            throw new GitHubUserAuthorizationException("GitHub answered GET " + uri + " with no body");
        }
        return body;
    }

    /**
     * One installation of this App. {@code targetType} is {@code Organization} or {@code User}; an enterprise
     * installation's account has no login.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserInstallation(
            @JsonProperty("id") long id,
            @JsonProperty("target_type") @Nullable String targetType,
            @JsonProperty("account") @Nullable Account account) {

        /**
         * Whether the token's user owns the account of this installation. Binding it hands the workspace every repository
         * that it covers, which can be more than this person may read, so seeing the installation is not enough.
         */
        public boolean ownedBy(String userToken, GitHubAppUserAuthorizationClient github) {
            if (account == null || account.login() == null) return false;
            return switch (targetType) {
                case "Organization" -> github.ownsOrganization(userToken, account.login());
                case "User" -> github.userId(userToken) == account.id();
                case null, default -> false;
            };
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Account(
                @JsonProperty("id") long id,
                @JsonProperty("login") @Nullable String login) {}
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record InstallationsPage(
            @JsonProperty("installations") @Nullable List<UserInstallation> installations) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record User(@JsonProperty("id") long id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Membership(
            @JsonProperty("role") @Nullable String role,
            @JsonProperty("state") @Nullable String state) {}
}
