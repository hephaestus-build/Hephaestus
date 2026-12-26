package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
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

/** A GitLab group, read with a token. The workspace follows all of its projects, or only the chosen ones. */
@Component
@RequiredArgsConstructor
class GitLabFirstSourceRules implements FirstSourceRules {
    private static final Duration LONGEST_READ = Duration.ofSeconds(10);

    private final ConfiguredGitLabInstance instance;
    private final CurrentAccountUsers accounts;
    private final GitLabClient gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Optional<String> setupUrl() {
        return instance.setupUrl();
    }

    @Override
    public String serverUrl(@Nullable String requested) {
        return instance.require(requested);
    }

    /**
     * The link proves the person's account on this server. Sign-in records it, while only a sync mirrors the actor, so
     * the first workspace has a link and no actor. Two links leave the owner ambiguous.
     */
    @Override
    public void requireLinkedPerson(@Nullable String requested) {
        var origin = ScmOrigin.of(instance.require(requested));
        long links = accounts.providerLinks(IdentityProviderType.GITLAB.name()).stream()
                .filter(link -> ScmOrigin.serverUrl(link).equals(origin))
                .count();
        if (links != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Connect exactly one GitLab account on this instance before creating a workspace.");
        }
    }

    @Override
    public boolean findsAccountById() {
        return true;
    }

    @Override
    public boolean choosesRepositories() {
        return true;
    }

    /** The user of the token, because a group is no person. */
    @Override
    public BootstrapOwner findOwner(String serverUrl, String token, String account) {
        var access = gitlab.ofToken(serverUrl, token);
        TokenUser user;
        try {
            user = access.read(LONGEST_READ, TokenUser.class, "/user").getBody();
        } catch (WebClientResponseException refused) {
            switch (ProviderReply.classify(ProviderReply.signalOf(refused), Instant.now())) {
                case ProviderReply.AuthLost _, ProviderReply.Forbidden _, ProviderReply.NotFound _ ->
                    throw withoutUser(account, serverUrl, refused);
                default -> throw refused;
            }
        }
        // A group ID is not a person's native ID: stored as the owner's mirror row, it could take the profile of the
        // GitLab user who has that ID, including an erased one (#6185).
        if (user == null || user.id() == null) throw withoutUser(account, serverUrl, null);
        String avatar = user.avatarUrl();
        // A self-hosted GitLab gives the path of a picture that it stores itself.
        if (avatar != null && avatar.startsWith("/")) avatar = access.serverUrl() + avatar;
        return new BootstrapOwner(user.id(), user.username(), user.name(), avatar, user.webUrl(), user.bot());
    }

    private static IllegalStateException withoutUser(String group, String serverUrl, @Nullable Exception refused) {
        return new IllegalStateException(
                "The GitLab token for group '" + group + "' at " + serverUrl
                        + " has no user identity. Use a token whose user GitLab returns from /api/v4/user.",
                refused);
    }

    private record TokenUser(
            @Nullable Long id,
            @Nullable String username,
            @Nullable String name,
            @JsonProperty("avatar_url") @Nullable String avatarUrl,
            @JsonProperty("web_url") @Nullable String webUrl,
            @Nullable Boolean bot) {}
}
