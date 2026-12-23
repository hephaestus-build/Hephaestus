package de.tum.cit.aet.hephaestus.work.scm.gitlab.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.spi.BootstrapOwnerLookup;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The user of the token, because a group is no person. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabBootstrapOwnerLookup implements BootstrapOwnerLookup {
    private static final Duration LONGEST_READ = Duration.ofSeconds(10);

    private final GitLabCalls gitlab;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Owner find(String serverUrl, String token, String account) {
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
        return new Owner(user.id(), user.username(), user.name(), avatar, user.webUrl(), user.bot());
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
