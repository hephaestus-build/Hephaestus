package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubClient;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * An organization or a person on github.com, read with a token. The GitHub App does not come this way: an installation
 * creates its workspace itself.
 */
@Component
@RequiredArgsConstructor
class GitHubFirstSourceRules implements FirstSourceRules {
    private static final Duration LONGEST_READ = Duration.ofSeconds(30);

    private final CurrentAccountUsers accounts;
    private final GitHubClient github;
    private final GitHubProperties settings;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /** A person starts with the App, so its installation page is the setup. */
    @Override
    public Optional<String> setupUrl() {
        return settings.app().offeredInstallationUrl();
    }

    @Override
    public String serverUrl(@Nullable String requested) {
        String only = GitHubTokenCheck.SERVER_URL;
        if (requested != null
                && !requested.isBlank()
                && ScmOrigin.serverUrl(requested).filter(only::equals).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Hephaestus reads GitHub only from " + only + ". Use that server address.");
        }
        return only;
    }

    /** The link proves the person. Sign-in records it, while only a sync mirrors the actor. */
    @Override
    public void requireLinkedPerson(@Nullable String requested) {
        if (accounts.providerLinks(IdentityProviderType.GITHUB.name()).isEmpty()) {
            throw new AccessForbiddenException("Connect your GitHub account before you create a GitHub workspace.");
        }
    }

    @Override
    public boolean findsAccountById() {
        return false;
    }

    @Override
    public boolean choosesRepositories() {
        return false;
    }

    /** The account itself, as GitHub shows it to the token. */
    @Override
    public BootstrapOwner findOwner(String serverUrl, String token, String account) {
        var user = github.ofToken(token)
                .read(LONGEST_READ, Profile.class, "/users/{login}", account)
                .getBody();
        if (user == null || user.id() == null) {
            throw new IllegalStateException("Failed to fetch GitHub user info for login '" + account + "'");
        }
        return new BootstrapOwner(user.id(), user.login(), user.name(), user.avatarUrl(), user.htmlUrl(), null);
    }

    /** GitHub answers a former path with the repository that has moved, so the path of the answer counts. */
    @Override
    public Optional<SelectedRepository> findRepository(String serverUrl, String token, String nameWithOwner) {
        String[] path = nameWithOwner.split("/", -1);
        if (path.length != 2 || path[0].isBlank() || path[1].isBlank()) return Optional.empty();
        RepositoryIdentity repository;
        try {
            repository = github.ofToken(token)
                    .read(LONGEST_READ, RepositoryIdentity.class, "/repos/{owner}/{name}", path[0], path[1])
                    .getBody();
        } catch (WebClientResponseException refused) {
            return switch (ProviderReply.classify(ProviderReply.signalOf(refused), Instant.now())) {
                case ProviderReply.AuthLost _, ProviderReply.Forbidden _, ProviderReply.NotFound _ -> Optional.empty();
                default -> throw refused;
            };
        }
        if (repository == null || repository.id() == null || repository.fullName() == null) return Optional.empty();
        return Optional.of(new SelectedRepository(repository.id(), repository.fullName()));
    }

    private record RepositoryIdentity(
            @Nullable Long id,
            @JsonProperty("full_name") @Nullable String fullName) {}

    private record Profile(
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @JsonProperty("avatar_url") @Nullable String avatarUrl,
            @JsonProperty("html_url") @Nullable String htmlUrl) {}
}
