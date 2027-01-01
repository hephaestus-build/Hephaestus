package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** An email resolves only to what is stored for it on the provider, never to a guess. */
class CommitAuthorResolverIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private CommitAuthorResolver resolver;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    private long github;
    private long gitlab;
    private String mark;

    @BeforeEach
    void providers() {
        github = provider(IdentityProviderType.GITHUB, "https://github.com");
        gitlab = provider(IdentityProviderType.GITLAB, "https://gitlab.com");
        mark = UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void shouldResolveAStoredEmailWhateverItsCase() {
        long user = user(gitlab, "login" + mark, "Some Name", mark + "@example.com");

        assertThat(resolver.resolveByEmail(
                        mark.toUpperCase(Locale.ROOT) + "@example.com", gitlab, IdentityProviderType.GITLAB))
                .isEqualTo(user);
    }

    @Test
    void shouldResolveNobodyWhenTheEmailOnlyMatchesAsAPattern() {
        user(gitlab, "login" + mark, "Some Name", mark + "@example.com");

        assertThat(resolver.resolveByEmail(mark.substring(0, 8) + "%@example.com", gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenTwoUsersOfTheProviderHaveTheEmail() {
        String email = mark + "@example.com";
        user(gitlab, "first" + mark, "First", email);
        user(gitlab, "second" + mark, "Second", email);

        assertThat(resolver.resolveByEmail(email, gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenTheEmailBelongsToAUserOfAnotherProvider() {
        user(github, "login" + mark, "Some Name", mark + "@example.com");

        assertThat(resolver.resolveByEmail(mark + "@example.com", gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    @Test
    void shouldResolveAGitHubNoreplyAddressByItsAccountId() {
        long user = user(github, "login" + mark, "Some Name", null);

        assertThat(resolver.resolveByEmail(
                        nativeIdOf(user) + "+renamed@users.noreply.github.com", github, IdentityProviderType.GITHUB))
                .isEqualTo(user);
    }

    @Test
    void shouldResolveNobodyWhenTheLoginInANoreplyAddressBelongsToAnotherAccount() {
        long user = user(github, "login" + mark, "Some Name", null);

        assertThat(resolver.resolveByEmail(
                        (nativeIdOf(user) + 1) + "+login" + mark + "@users.noreply.github.com",
                        github,
                        IdentityProviderType.GITHUB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenANoreplyAddressHoldsNoAccountId() {
        user(github, "login" + mark, "Some Name", null);

        assertThat(resolver.resolveByEmail(
                        "login" + mark + "@users.noreply.github.com", github, IdentityProviderType.GITHUB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenAGitHubNoreplyAddressIsOnGitLab() {
        long user = user(gitlab, "login" + mark, "Some Name", null);

        assertThat(resolver.resolveByEmail(
                        nativeIdOf(user) + "+login@users.noreply.github.com", gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenOnlyTheLocalPartEqualsALogin() {
        user(gitlab, "login" + mark, "Some Name", null);

        assertThat(resolver.resolveByEmail("login" + mark + "@elsewhere.example", gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    @Test
    void shouldResolveNobodyWhenOnlyTheLocalPartEqualsADisplayName() {
        user(gitlab, "login" + mark, "Ada" + mark + " Lovelace", null);

        assertThat(resolver.resolveByEmail(
                        "ada" + mark + ".lovelace@elsewhere.example", gitlab, IdentityProviderType.GITLAB))
                .isNull();
    }

    private long nativeIdOf(long user) {
        return users.findById(user).orElseThrow().getNativeId();
    }

    private long provider(IdentityProviderType type, String serverUrl) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)))
                .getId());
    }

    private long user(long serverId, String login, String name, @Nullable String email) {
        var user = new ProviderUser();
        user.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, 1_000_000_000_000_000_000L));
        user.setLogin(login);
        user.setName(name);
        if (email != null) user.setEmail(email);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://example.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setServerId(serverId);
        return Objects.requireNonNull(users.save(user).getId());
    }
}
