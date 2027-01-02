package de.tum.cit.aet.hephaestus.accounts.privacy.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.web.IdentityProviderUse;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
    private GitProviderRegistry servers;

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
    private ProviderUserRepository users;

    @Test
    void shouldReadExactProviderProfilesForTheCurrentAccountAndLinkedIdentities() {
        var account = accountRepository.save(new Account("Profile owner"));
        var github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "42");
        var gitlab = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "42");
        github.setLastLoginAt(Instant.now());
        identityRepository.saveAndFlush(github);
        users.saveAndFlush(TestUserFactory.createUser(
                42,
                "hub-profile",
                gitProviderRepository.findById(github.getServerId()).orElseThrow()));
        users.saveAndFlush(TestUserFactory.createUser(
                42,
                "lab-profile",
                gitProviderRepository.findById(gitlab.getServerId()).orElseThrow()));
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
                .isEqualTo("hub-profile");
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
                        .containsExactlyInAnyOrder("hub-profile", "lab-profile"));
    }

    @Test
    @UnboundEntryPoint
    void unlinkSecondaryIdentityDisablesItAndKeepsTheRest(
            @Autowired WorkspaceRepository workspaces, @Autowired MembershipRepository memberships) {
        record Member(long account, long github, long gitlab, String token) {}
        var member = fixtureSql.first().bind().call(() -> {
            Account account = accountRepository.save(new Account("Two-provider User"));
            Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-1");
            Identity gitlab = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-1");
            var workspace = WorkspaceTestFixtures.saveWithSettings(
                    workspaces, fixtureSql, WorkspaceTestFixtures.activeWorkspace("open-team"));
            var membership = new Membership();
            membership.setId(new Membership.Id(workspace.getId(), account.getId()));
            membership.setWorkspace(workspace);
            membership.setRole(Membership.WorkspaceRole.MEMBER);
            memberships.saveAndFlush(membership);
            return new Member(
                    persistedId(account.getId()),
                    persistedId(github.getId()),
                    persistedId(gitlab.getId()),
                    tokenFor(account));
        });
        webTestClient
                .get()
                .uri("/workspaces/open-team/members/me")
                .headers(h -> h.setBearerAuth(member.token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/user/identities/{id}", member.github())
                .headers(h -> {
                    h.setBearerAuth(member.token());
                    h.set("Referer", "https://hephaestus.build/w/open-team");
                })
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        fixtureSql.first().bind().run(() -> {
            assertThat(identityRepository
                            .findById(member.github())
                            .orElseThrow()
                            .getDisabledAt())
                    .isNotNull();
            assertThat(identityRepository.findActiveByAccountId(member.account()))
                    .extracting(Identity::getId)
                    .containsExactly(member.gitlab());
        });
    }

    @Test
    void shouldExcludeOnlyTheDisconnectedIdentityFromActiveLinksWhenTwoProvidersShareASubject(
            @Autowired AccountIdentityQuery links) {
        var owner = accountRepository.save(new Account("Owner"));
        var other = accountRepository.save(new Account("Other"));
        long ownerId = persistedId(owner.getId());
        long otherId = persistedId(other.getId());
        var remaining = seedLink(owner, IdentityProviderType.GITHUB, "https://github.com", "71");
        var removed = seedLink(owner, IdentityProviderType.GITLAB, "https://gitlab.com", "42");
        var sameSubject = seedLink(other, IdentityProviderType.GITHUB, "https://github.com", "42");
        var accounts = List.of(ownerId, otherId);
        var token = tokenFor(owner);

        var before = links.activeLinksForAccounts(List.of(ownerId));
        assertThat(before).containsOnlyKeys(ownerId);
        assertThat(before.get(ownerId)).containsExactlyInAnyOrder(viewOf(remaining), viewOf(removed));
        assertThat(links.linkedServers(ownerId, IdentityProviderType.GITLAB)).containsExactly("https://gitlab.com");
        assertThat(links.resolveActiveAccountId(removed.getServerId(), "42", null))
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
        assertThat(links.linkedServers(ownerId, IdentityProviderType.GITLAB)).isEmpty();
        assertThat(links.linkedServers(ownerId, IdentityProviderType.GITHUB)).containsExactly("https://github.com");
        assertThat(links.linksForAccounts(accounts))
                .isEqualTo(Map.of(
                        ownerId, List.of(viewOf(remaining), viewOf(removed)), otherId, List.of(viewOf(sameSubject))));
        assertThat(links.resolveActiveAccountId(removed.getServerId(), "42", null))
                .isEmpty();
        assertThat(links.resolveActiveAccountIds(removed.getServerId(), List.of("42", "71"), null))
                .isEmpty();
        assertThat(links.resolveActiveAccountIds(sameSubject.getServerId(), List.of("42", "71"), null))
                .isEqualTo(Map.of("42", otherId, "71", ownerId));
        assertThat(links.resolveHolderAccountId(removed.getServerId(), "42", removed.getProviderTeamId()))
                .contains(ownerId);
        assertThat(links.resolveActiveAccountId(sameSubject.getServerId(), "42", null))
                .contains(otherId);
    }

    private static AccountIdentityQuery.IdentityView viewOf(Identity link) {
        return new AccountIdentityQuery.IdentityView(
                link.getId(), link.getServerId(), link.getProviderUserKey(), link.getProviderTeamId());
    }

    @Test
    void shouldAskAStaleSessionToSignInAgainAndUnlinkNothing() {
        Account account = accountRepository.save(new Account("Stale-session User"));
        Identity github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-stale");
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-stale");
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
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-rev");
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
        long claimed = people.claim(new PersonIdentity(disabled.getServerId(), disabled.getProviderUserKey(), null));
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
                .isEqualTo("You cannot disconnect this account because you have no other account to sign in with."
                        + " Connect another one first, or delete your account.");

        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .hasSize(1);
    }

    @Test
    void shouldKeepTheLastAvailableSignInWhenAnotherProviderIsDisabled() {
        var account = accountRepository.save(new Account("Two links"));
        var github = seedLink(account, IdentityProviderType.GITHUB, "https://github.com", "gh-only");
        var turnedOff = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-disabled");
        String token = tokenFor(account);
        var other = loginProviders
                .findByTypeAndBaseUrl(LoginProvider.ProviderType.GITLAB, ServerAddress.of("https://gitlab.com"))
                .orElseThrow();
        other.setEnabled(false);
        loginProviders.saveAndFlush(other);

        webTestClient
                .get()
                .uri("/user/identities")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AccountWebController.IdentityViewDTO.class)
                .value(views -> assertThat(views)
                        .filteredOn(AccountWebController.IdentityViewDTO::canDisconnect)
                        .extracting(AccountWebController.IdentityViewDTO::id)
                        .containsExactly(persistedId(turnedOff.getId())));
        webTestClient
                .delete()
                .uri("/user/identities/{id}", github.getId())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/user/identities/{id}", turnedOff.getId())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(identityRepository.findActiveByAccountId(persistedId(account.getId())))
                .extracting(Identity::getId)
                .containsExactly(persistedId(github.getId()));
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
        var figma = seedLink(account, IdentityProviderType.FIGMA, "https://www.figma.com", "stable-id");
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
                            assertThat(view.use()).isEqualTo(IdentityProviderUse.SIGN_IN);
                            assertThat(view.linkedAt()).isNotNull();
                            var person = (ProviderReference.Visible) view.reference();
                            assertThat(person.title()).isEqualTo("Figma");
                            assertThat(person.toString()).doesNotContain("stable-id");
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
        String issuer = "https://login.example.org/realms/students/";
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId("students");
        provider.setType(LoginProvider.ProviderType.OIDC);
        provider.setDisplayName("School Login");
        provider.setBaseUrl(issuer);
        provider.setServerId(servers.resolveServerId(provider.getType().name(), provider.getBaseUrl()));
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
                        .singleElement()
                        .satisfies(view -> {
                            assertThat(view.displayName()).isEqualTo("School Login");
                            var person = (ProviderReference.Visible) view.reference();
                            assertThat(person.title()).isEqualTo("School Login");
                            assertThat(person.origin().host()).isEqualTo("login.example.org");
                            assertThat(person.toString()).doesNotContain("opaque-subject", "realms/students");
                        }));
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
        seedLink(me, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-me");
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
        seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-x");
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
        Identity b = seedLink(account, IdentityProviderType.GITLAB, "https://gitlab.com", "gl-race");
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

    private Identity seedLink(Account account, IdentityProviderType type, String serverUrl, String subject) {
        var loginType = LoginProvider.ProviderType.valueOf(type.name());
        if (loginProviders
                .findByTypeAndBaseUrl(loginType, ServerAddress.forProvider(loginType.name(), serverUrl))
                .isEmpty()) {
            var login = new LoginProvider();
            login.setRegistrationId(type.name().toLowerCase(Locale.ROOT));
            login.setType(loginType);
            login.setDisplayName(type.name());
            login.setBaseUrl(serverUrl);
            login.setServerId(servers.resolveServerId(login.getType().name(), login.getBaseUrl()));
            login.setClientId("client-id");
            login.replaceClientSecret("client-secret", systemSecrets);
            login.setScopes(
                    type == IdentityProviderType.FIGMA
                            ? "current_user:read file_content:read file_versions:read"
                            : "read:user");
            loginProviders.saveAndFlush(login);
        }
        IdentityProvider provider = gitProviderRepository
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(type, serverUrl)));
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(persistedId(provider.getId()));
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
