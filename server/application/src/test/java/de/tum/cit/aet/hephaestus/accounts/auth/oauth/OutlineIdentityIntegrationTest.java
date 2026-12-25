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

class OutlineIdentityIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private SystemSecrets systemSecrets;

    private final long test = Unique.id();

    private final String outlineUser = own("0aa1bb2c");

    /** The address of the person who signs in, as the providers verified it. */
    private final String email = outlineUser + "@example.com";

    private static final String OUTLINE_TEAM = "9ff8ee7d-team";

    @Autowired
    private AccountProvisioningService service;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private LoginProviderRepository loginProviderRepository;

    @Test
    void linkingOutlineAttachesExactlyOneOutlineIdentityToTheSameAccount() {
        seedProvider(own("github-outlinelink"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("outline-link"), LoginProvider.ProviderType.OUTLINE);

        Account github = service.resolveOrProvision(
                        own("github-outlinelink"),
                        own("gh-2"),
                        githubPrincipal(own("gh-2"), email, "octocat"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        // While authenticated, they link their wiki identity (simulated auth.info principal).
        AccountProvisioningService.ProvisionResult linked = service.resolveOrProvision(
                own("outline-link"),
                outlineUser,
                outlinePrincipal(outlineUser, OUTLINE_TEAM, email),
                AuthIntentCookie.Intent.link(persistedId(github.getId()), "/settings"));

        assertThat(linked.identityLinked()).isTrue();
        assertThat(linked.account().getId()).isEqualTo(persistedId(github.getId()));
        assertThat(accountRepository.findById(persistedId(github.getId()))).isPresent();

        List<Identity> links = identityRepository.findActiveByAccountId(persistedId(github.getId()));
        assertThat(links).extracting(Identity::getProviderUserKey).containsExactlyInAnyOrder(own("gh-2"), outlineUser);
        Identity outline = links.stream()
                .filter(l -> l.getProviderUserKey().equals(outlineUser))
                .findFirst()
                .orElseThrow();
        assertThat(outline.getProviderTeamId()).isEqualTo(OUTLINE_TEAM);
        assertThat(outline.getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL);
    }

    @Test
    void outlineLoginModeIsRefusedBecauseTheProviderIsLinkOnly() {
        seedProvider(own("outline-loginmode"), LoginProvider.ProviderType.OUTLINE);

        // LOGIN mode on a link-only provider — the success handler maps this to
        // /auth/error?code=link_requires_auth.
        assertThatThrownBy(() -> service.resolveOrProvision(
                        own("outline-loginmode"),
                        outlineUser,
                        outlinePrincipal(outlineUser, OUTLINE_TEAM, email),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(LinkOnlyProviderLoginException.class);

        assertThat(accountRepository.findByPrimaryEmail(email)).isEmpty();
    }

    @Test
    void unauthenticatedOutlineLinkStartCreatesNoAccount() {
        seedProvider(own("outline-noauth"), LoginProvider.ProviderType.OUTLINE);

        // A LINK-mode callback with no authenticated account binding must fail closed — never an
        // orphan.
        assertThatThrownBy(() -> service.resolveOrProvision(
                        own("outline-noauth"),
                        outlineUser,
                        outlinePrincipal(outlineUser, OUTLINE_TEAM, email),
                        AuthIntentCookie.Intent.link(null, "/settings")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(accountRepository.findByPrimaryEmail(email)).isEmpty();
    }

    @Test
    void relinkingAnOutlineIdentityOwnedByAnotherAccountIsRefused() {
        seedProvider(own("github-outlineconflict-a"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("github-outlineconflict-b"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("outline-conflict"), LoginProvider.ProviderType.OUTLINE);

        Account owner = service.resolveOrProvision(
                        own("github-outlineconflict-a"),
                        own("gh-owner"),
                        githubPrincipal(own("gh-owner"), own("owner") + "@example.com", "owner"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        service.resolveOrProvision(
                own("outline-conflict"),
                outlineUser,
                outlinePrincipal(outlineUser, OUTLINE_TEAM, own("owner") + "@example.com"),
                AuthIntentCookie.Intent.link(persistedId(owner.getId()), "/settings"));

        Account attacker = service.resolveOrProvision(
                        own("github-outlineconflict-b"),
                        own("gh-attacker"),
                        githubPrincipal(own("gh-attacker"), own("attacker") + "@example.com", "attacker"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        assertThatThrownBy(() -> service.resolveOrProvision(
                        own("outline-conflict"),
                        outlineUser,
                        outlinePrincipal(outlineUser, OUTLINE_TEAM, own("attacker") + "@example.com"),
                        AuthIntentCookie.Intent.link(persistedId(attacker.getId()), "/settings")))
                .isInstanceOf(AccountLinkConflictException.class);

        assertThat(identityRepository.findActiveByAccountId(persistedId(attacker.getId())))
                .extracting(Identity::getProviderUserKey)
                .containsExactly(own("gh-attacker"));
        assertThat(identityRepository.findActiveByAccountId(persistedId(owner.getId())))
                .extracting(Identity::getProviderUserKey)
                .contains(outlineUser);
    }

    /** The name as this test alone uses it, always the same within the test. */
    private String own(String name) {
        return name + "-" + test;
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
        provider.setScopes(type == LoginProvider.ProviderType.OUTLINE ? "read" : "read:user");
        loginProviderRepository.save(provider);
    }

    private static OAuth2User githubPrincipal(String subject, String email, String login) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", subject, "login", login, "email", email, "email_verified", true),
                "id");
    }

    private static OAuth2User outlinePrincipal(String subject, String teamId, String email) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", subject, "team_id", teamId, "team_name", "Acme", "name", "Ada Lovelace", "email", email),
                "id");
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
