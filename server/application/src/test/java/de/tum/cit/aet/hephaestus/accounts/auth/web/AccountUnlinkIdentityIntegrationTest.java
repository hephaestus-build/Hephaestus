package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class AccountUnlinkIdentityIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LoginProviderRepository loginProviders;

    @Autowired
    private SystemSecrets systemSecrets;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private UserRepository users;

    @Test
    void shouldReadExactProviderProfilesForTheCurrentAccountAndLinkedIdentities() {
        var account = accountRepository.save(new Account("Profile owner"));
        long person = Unique.id();
        String hubProfile = Unique.name("hub-profile");
        String labProfile = Unique.name("lab-profile");
        var github = seedLinkAs(Long.toString(person), account, IdentityProviderType.GITHUB, "https://github.com");
        var gitlab = seedLinkAs(Long.toString(person), account, IdentityProviderType.GITLAB, "https://gitlab.com");
        github.setLastLoginAt(Instant.now());
        identityRepository.saveAndFlush(github);
        users.saveAndFlush(TestUserFactory.createUser(
                person,
                hubProfile,
                gitProviderRepository.findById(github.getProviderId()).orElseThrow()));
        users.saveAndFlush(TestUserFactory.createUser(
                person,
                labProfile,
                gitProviderRepository.findById(gitlab.getProviderId()).orElseThrow()));
        String token = tokenFor(account);
        webTestClient
                .get()
                .uri("/user")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.username")
                .isEqualTo(hubProfile);
        webTestClient
                .get()
                .uri("/user/identities")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AccountWebController.IdentityViewDTO.class)
                .value(views -> assertThat(views)
                        .extracting(AccountWebController.IdentityViewDTO::username)
                        .containsExactlyInAnyOrder(hubProfile, labProfile));
    }

    @Test
    void unlinkSecondaryIdentityDisablesItAndKeepsTheRest() {
        Account account = accountRepository.save(new Account("Two-provider User"));
        Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-1");
        Identity gitlab = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-1");
        String token = tokenFor(account);

        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(github.getId()))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(identityRepository
                        .findById(persistedId(github.getId()))
                        .orElseThrow()
                        .getDisabledAt())
                .isNotNull();
        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .extracting(Identity::getId)
                .containsExactly(persistedId(gitlab.getId()));
    }

    @Test
    void shouldExcludeOnlyTheDisconnectedIdentityFromActiveLinksWhenTwoProvidersShareASubject(
            @Autowired AccountIdentityQuery links) {
        var owner = accountRepository.save(new Account("Owner"));
        var other = accountRepository.save(new Account("Other"));
        String shared = Long.toString(Unique.id());
        long ownerId = persistedId(owner.getId());
        long otherId = persistedId(other.getId());
        var remaining = seedLink(owner, IdentityProviderType.GITHUB, "https://github.com", "remaining");
        var removed = seedLinkAs(shared, owner, IdentityProviderType.GITLAB, "https://gitlab.com");
        var sameSubject = seedLinkAs(shared, other, IdentityProviderType.GITHUB, "https://github.com");
        var accounts = List.of(ownerId, otherId);
        var token = tokenFor(owner);

        var before = links.activeLinksForAccounts(List.of(ownerId));
        assertThat(before).containsOnlyKeys(ownerId);
        assertThat(before.get(ownerId)).containsExactlyInAnyOrder(viewOf(remaining), viewOf(removed));
        assertThat(links.resolveActiveAccountId(removed.getProviderId(), shared, null))
                .contains(ownerId);

        webTestClient
                .delete()
                .uri("/user/identities/{id}", removed.getId())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(links.activeLinksForAccounts(accounts))
                .isEqualTo(Map.of(ownerId, List.of(viewOf(remaining)), otherId, List.of(viewOf(sameSubject))));
        assertThat(links.linksForAccounts(accounts))
                .isEqualTo(Map.of(
                        ownerId, List.of(viewOf(remaining), viewOf(removed)), otherId, List.of(viewOf(sameSubject))));
        assertThat(links.resolveActiveAccountId(removed.getProviderId(), shared, null))
                .isEmpty();
        assertThat(links.resolveHolderAccountId(removed.getProviderId(), shared, removed.getProviderTeamId()))
                .contains(ownerId);
        assertThat(links.resolveActiveAccountId(sameSubject.getProviderId(), shared, null))
                .contains(otherId);
    }

    private static AccountIdentityQuery.IdentityView viewOf(Identity link) {
        return new AccountIdentityQuery.IdentityView(
                link.getId(), link.getProviderId(), link.getProviderUserKey(), link.getProviderTeamId());
    }

    @Test
    void shouldAskAStaleSessionToSignInAgainAndUnlinkNothing() {
        Account account = accountRepository.save(new Account("Stale-session User"));
        Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-stale");
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-stale");
        String stale = jwtIssuer
                .issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.session(null, Instant.now().minusSeconds(3600)),
                        null)
                .value();

        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(github.getId()))
                .headers(h -> h.setBearerAuth(stale))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .hasSize(2);
    }

    @Test
    void unlinkIsReversibleTheSameProviderCanBeRelinked() {
        Account account = accountRepository.save(new Account("Reversible User"));
        Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-rev");
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-rev");
        String token = tokenFor(account);

        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(github.getId()))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        var disabled = identityRepository.findById(persistedId(github.getId())).orElseThrow();
        assertThat(disabled.getDisabledAt()).isNotNull();
        long claimed = people.claim(new PersonIdentity(disabled.getProviderId(), disabled.getProviderUserKey(), null));
        assertThat(claimed).isEqualTo(persistedId(account.getId()));
        var relinked = identityRepository.findById(persistedId(github.getId())).orElseThrow();
        assertThat(relinked.getDisabledAt()).isNull();
        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .extracting(Identity::getId)
                .contains(persistedId(relinked.getId()));
    }

    @Test
    void cannotUnlinkTheOnlyRemainingIdentity() {
        Account account = accountRepository.save(new Account("Single-provider User"));
        Identity only = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-only");
        String token = tokenFor(account);

        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(only.getId()))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You cannot disconnect your only sign-in method. Connect another provider"
                        + " first, or delete your account.");

        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .hasSize(1);
    }

    @Test
    void shouldKeepAnOidcIdentityAsTheLastSignInMethodWhenGitHubIsUnlinked() {
        Account account = accountRepository.save(new Account("OIDC User"));
        Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-oidc");
        // An issuer can have a path, and its subject is an opaque string.
        Identity oidc = seedLink(
                account,
                IdentityProviderType.OIDC,
                "https://login.example.org/realms/school",
                "3f6c2a1e-9b1d-4f0e-a2c4-5d6e7f8a9b0c");
        String token = tokenFor(account);

        webTestClient
                .get()
                .uri("/user/identities")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AccountWebController.IdentityViewDTO.class)
                .value(views -> assertThat(views)
                        .extracting(AccountWebController.IdentityViewDTO::providerType)
                        .containsExactlyInAnyOrder("GITHUB", "OIDC"));
        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(github.getId()))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(oidc.getId()))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .extracting(Identity::getId)
                .containsExactly(persistedId(oidc.getId()));
    }

    @Test
    void figmaShowsTheLinkDateAndCannotBeDisconnectedAsTheLastSignIn() {
        var account = accountRepository.save(new Account("Figma member"));
        var github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-figma");
        var figma = seedLink(account, IdentityProviderType.FIGMA, "https://figma.example", "stable-id");
        String token = tokenFor(account);
        webTestClient
                .get()
                .uri("/user/identities")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AccountWebController.IdentityViewDTO.class)
                .value(views -> assertThat(views)
                        .filteredOn(view -> view.providerType().equals("FIGMA"))
                        .singleElement()
                        .satisfies(view -> {
                            assertThat(view.linkedAt()).isNotNull();
                            assertThat(view.linkConfirmation()).isNull();
                            assertThat(view.displayName()).isNull();
                            assertThat(view.avatarUrl()).isNull();
                        }));
        webTestClient
                .delete()
                .uri("/user/identities/{id}", github.getId())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent();
        webTestClient
                .delete()
                .uri("/user/identities/{id}", figma.getId())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409);
        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .extracting(Identity::getId)
                .containsExactly(figma.getId());
    }

    /** No mirror names an OIDC identity, so its login provider names it, and the issuer keeps its path. */
    @Test
    void shouldNameAnOidcIdentityByItsProviderAndReportItsExactIssuer() {
        String registration = Unique.name("students");
        String issuer = "https://login.example.org/realms/" + registration + "/";
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registration);
        provider.setType(LoginProvider.ProviderType.OIDC);
        provider.setDisplayName("School Login");
        provider.setBaseUrl(issuer);
        provider.setClientId("client-id");
        provider.replaceClientSecret("client-secret", systemSecrets);
        provider.setScopes("openid profile email");
        loginProviders.save(provider);
        Account account = accountRepository.save(new Account("OIDC named"));
        seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-named");
        seedLink(account, IdentityProviderType.OIDC, issuer, "6b0d1c2e-opaque-subject");
        String token = tokenFor(account);

        webTestClient
                .get()
                .uri("/user/identities")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AccountWebController.IdentityViewDTO.class)
                .value(views -> assertThat(views)
                        .filteredOn(view -> view.providerType().equals("OIDC"))
                        .extracting(AccountWebController.IdentityViewDTO::displayName)
                        .containsExactly("School Login"));
        webTestClient
                .get()
                .uri("/user")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.linkedProviders[?(@.type == 'OIDC')].serverUrl")
                .isEqualTo(issuer);
    }

    @Test
    void cannotUnlinkAnotherAccountsIdentity() {
        Account me = accountRepository.save(new Account("Me"));
        seedLink(me, IdentityProviderType.GITHUB, "https://github.com", "gh-me");
        seedLink(me, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-me");
        String myToken = tokenFor(me);

        Account other = accountRepository.save(new Account("Other"));
        Identity otherGithub = seedLink(other, IdentityProviderType.GITHUB, "https://github.com", "gh-other");

        webTestClient
                .delete()
                .uri("/user/identities/{id}", persistedId(otherGithub.getId()))
                .headers(h -> h.setBearerAuth(myToken))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(identityRepository.findActiveByAccountId(persistedId(other.getId())))
                .extracting(Identity::getId)
                .containsExactly(persistedId(otherGithub.getId()));
    }

    @Test
    void unlinkingAnUnknownIdentityIs404() {
        Account account = accountRepository.save(new Account("User"));
        seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-x");
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-x");
        String token = tokenFor(account);

        webTestClient
                .delete()
                .uri("/user/identities/{id}", 9_999_999L)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void concurrentUnlinksCannotDrainTheAccountToZero() throws Exception {
        Account account = accountRepository.save(new Account("Race User"));
        Identity a = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-race");
        Identity b = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.lrz.de", "gl-race");
        String token = tokenFor(account);

        // Fire both unlinks at once. The pessimistic write-lock over the account's active links
        // serializes them, so exactly one wins (204) and the other re-reads count 1 and is rejected
        // (409) — the account always keeps a sign-in method. Without the lock both would pass the
        // guard and the account would be drained to zero.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> first = pool.submit(unlinkStatus(token, persistedId(a.getId()), ready, go));
            Future<Integer> second = pool.submit(unlinkStatus(token, persistedId(b.getId()), ready, go));
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();

            int s1 = first.get(15, TimeUnit.SECONDS);
            int s2 = second.get(15, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(204, 409);
        } finally {
            pool.shutdownNow();
        }

        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .hasSize(1);
    }

    private Callable<Integer> unlinkStatus(String token, Long identityId, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return webTestClient
                    .delete()
                    .uri("/user/identities/{id}", identityId)
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
        };
    }

    /** A link whose subject no other test has. */
    private Identity seedLink(Account account, IdentityProviderType type, String serverUrl, String name) {
        return seedLinkAs(Unique.name(name), account, type, serverUrl);
    }

    private Identity seedLinkAs(String subject, Account account, IdentityProviderType type, String serverUrl) {
        IdentityProvider provider = IdentityProviderFixtures.provider(gitProviderRepository, type, serverUrl);
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(persistedId(provider.getId()));
        link.setProviderUserKey(subject);
        return identityRepository.save(link);
    }

    private String tokenFor(Account account) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
