package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

class SlackIdentityIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private SystemSecrets systemSecrets;

    @Autowired
    private AccountProvisioningService service;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private LoginProviderRepository loginProviderRepository;

    @Test
    void linkingSlackAttachesExactlyOneSlackIdentityToTheSameAccount() {
        String githubLogin = Unique.name("github-slacklink");
        String slackLink = Unique.name("slack-link");
        String developer = Unique.name("gh-1");
        String slackUser = Unique.name("U1");
        String email = Unique.name("dev") + "@example.com";
        seedProvider(githubLogin, LoginProvider.ProviderType.GITHUB);
        seedProvider(slackLink, LoginProvider.ProviderType.SLACK);

        // A developer signs in with GitHub → their base account.
        Account github = service.resolveOrProvision(
                        githubLogin,
                        developer,
                        githubPrincipal(developer, email, "octocat"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        // While authenticated, they link "Sign in with Slack" (simulated id_token: sub=slackUser,
        // team_id=T1).
        AccountProvisioningService.ProvisionResult linked = service.resolveOrProvision(
                slackLink,
                slackUser,
                slackPrincipal(slackUser, "T1", email),
                AuthIntentCookie.Intent.link(persistedId(github.getId()), "/settings"));

        assertThat(linked.identityLinked()).isTrue();
        assertThat(linked.account().getId()).isEqualTo(persistedId(github.getId()));
        assertThat(accountRepository.findById(persistedId(github.getId()))).isPresent();

        // Exactly one SLACK identity link (subject slackUser, team T1, MANUAL_LINK) now hangs off the SAME
        // account.
        List<Identity> links = identityRepository.findActiveByAccountId(persistedId(github.getId()));
        assertThat(links).extracting(Identity::getProviderUserKey).containsExactlyInAnyOrder(developer, slackUser);
        Identity slack = links.stream()
                .filter(l -> l.getProviderUserKey().equals(slackUser))
                .findFirst()
                .orElseThrow();
        assertThat(slack.getProviderTeamId()).isEqualTo("T1");
        assertThat(slack.getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL);
    }

    @Test
    void unauthenticatedSlackLinkStartCreatesNoAccount() {
        String slackNoAuth = Unique.name("slack-noauth");
        String email = Unique.name("dev") + "@example.com";
        seedProvider(slackNoAuth, LoginProvider.ProviderType.SLACK);

        // A LINK-mode Slack callback with no authenticated account binding must fail closed — never
        // an orphan.
        assertThatThrownBy(() -> service.resolveOrProvision(
                        slackNoAuth,
                        "U1",
                        slackPrincipal("U1", "T1", email),
                        AuthIntentCookie.Intent.link(null, "/settings")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(accountRepository.findByPrimaryEmail(email)).isEmpty();
    }

    private void seedProvider(String registrationId, LoginProvider.ProviderType type) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setDisplayName(registrationId);
        // A baseUrl unique per registrationId keeps uq_login_provider_type_base_url + the
        // git_provider
        // (type, server_url) key collision-free across the tests in this class.
        provider.setBaseUrl("https://" + registrationId + ".example");
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes(type == LoginProvider.ProviderType.SLACK ? "openid profile email" : "read:user");
        loginProviderRepository.save(provider);
    }

    private static OAuth2User githubPrincipal(String subject, String email, String login) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", subject, "login", login, "email", email, "email_verified", true),
                "id");
    }

    private static OAuth2User slackPrincipal(String subject, String teamId, String email) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of(
                        "sub",
                        subject,
                        "https://slack.com/team_id",
                        teamId,
                        "name",
                        "Slack Dev",
                        "email",
                        email,
                        "email_verified",
                        true),
                "sub");
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
