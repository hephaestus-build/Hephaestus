package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.Assertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class AccountProvisioningIntegrationTest extends RealAuthIntegrationTest {

    private static final String CONFIRMED = "2026-01-02T03:04:05.678Z";

    /** Starts the names and addresses of the test, which no other test then has. */
    private final String prefix = Unique.name("t") + "-";

    /** Older than every record that these tests store. */
    private static final String CREATED = "2020-01-01T00:00:00Z";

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

    @Autowired
    private ProviderBinding providerBinding;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldLinkADisconnectedFigmaIdentityToAnotherAccountAfterFreshProof() {
        String registration = "figma-relink-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.FIGMA);
        long first =
                persistedId(accountRepository.saveAndFlush(new Account("First")).getId());
        long second = persistedId(
                accountRepository.saveAndFlush(new Account("Second")).getId());
        var principal =
                new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", "figma-42"), "id");
        service.resolveOrProvision(
                registration, principal.getName(), principal, AuthIntentCookie.Intent.link(first, null));
        var original = identityRepository.findByAccount_Id(first).getFirst();
        original.setDisabledAt(Instant.EPOCH);
        identityRepository.saveAndFlush(original);

        var result = service.resolveOrProvision(
                registration, principal.getName(), principal, AuthIntentCookie.Intent.link(second, null));

        assertThat(identityRepository.findByAccount_Id(first)).isEmpty();
        assertThat(identityRepository.findActiveByAccountId(second))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getId()).isEqualTo(result.linkedIdentityId()).isNotEqualTo(original.getId());
                    assertThat(row.getProviderUserKey()).isEqualTo(principal.getName());
                    assertThat(row.getProviderTeamId()).isEmpty();
                });
    }

    @Test
    void shouldMoveASlackConversationWhenItsUnclaimedIdentityCompletesLinkSignIn() {
        String registration = "slack-claim-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.SLACK);
        long provider = providers.resolveProviderId("SLACK", "https://" + registration + ".example");
        String subject = "U" + UUID.randomUUID().toString().substring(0, 8);
        var identity = new PersonIdentity(provider, subject, "T1");
        long source = people.ensureHuman(identity, "Slack developer").requireAccountId();
        long target = persistedId(accountRepository
                .saveAndFlush(new Account("Claiming developer"))
                .getId());
        long workspace = persistedId(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("claim-" + UUID.randomUUID()))
                .getId());
        UUID conversation = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at,
                                          slack_team_id, slack_user_id, slack_channel_id)
                VALUES (?, ?, ?, now(), now(), 'T1', ?, 'D1')
                """, conversation, workspace, source, subject);
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", subject, "team_id", "T1"), "id");

        var result = service.resolveOrProvision(
                registration, subject, principal, AuthIntentCookie.Intent.link(target, null));

        assertThat(result.identityLinked()).isTrue();
        assertThat(result.account().getId()).isEqualTo(target);
        assertThat(jdbc.queryForMap("SELECT account_id, slack_channel_id FROM conversation WHERE id = ?", conversation))
                .containsEntry("account_id", target)
                .containsEntry("slack_channel_id", "D1");
        assertThat(accountRepository.findById(source)).isEmpty();
    }

    @Test
    void shouldReleaseOnlyTheVerifiedSlackTeamAndKeepTheDisconnectIfLinkingFails() {
        String registration = "slack-relink-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.SLACK);
        long provider = providers.resolveProviderId("SLACK", "https://" + registration + ".example");
        long first =
                persistedId(accountRepository.saveAndFlush(new Account("First")).getId());
        var second = accountRepository.saveAndFlush(new Account("Second"));
        long target = persistedId(second.getId());
        String subject = "U" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO identity (account_id, provider_id, provider_user_key, provider_team_id, linked_via, disabled_at)
                VALUES (?, ?, ?, 'T1', 'MANUAL', now()), (?, ?, ?, 'T2', 'MANUAL', now())
                """, first, provider, subject, first, provider, subject);
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", subject, "team_id", "T1"), "id");
        var intent = AuthIntentCookie.Intent.link(target, null);

        second.block();
        var blocked = accountRepository.saveAndFlush(second);
        assertThatThrownBy(() -> service.resolveOrProvision(registration, subject, principal, intent))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(identityRepository.findByAccount_Id(first))
                .extracting(Identity::getProviderTeamId)
                .containsExactlyInAnyOrder("T1", "T2");

        blocked.unblock(false);
        accountRepository.saveAndFlush(blocked);
        assertThat(service.resolveOrProvision(registration, subject, principal, intent)
                        .identityLinked())
                .isTrue();
        assertThat(identityRepository.isActiveLink(target, provider, subject, "T1"))
                .isTrue();
        assertThat(identityRepository.findByAccount_Id(first)).singleElement().satisfies(row -> {
            assertThat(row.getProviderTeamId()).isEqualTo("T2");
            assertThat(row.getDisabledAt()).isNotNull();
        });
    }

    @Test
    void shouldRollBackNewlyClaimedAccountWhenTheEnclosingProvisioningTransactionFails() {
        String registration = "rollback-" + UUID.randomUUID();
        String subject = "subject-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.GITHUB);
        var createdId = new AtomicLong();
        var transaction = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    var resolved = service.resolveOrProvision(
                            registration,
                            subject,
                            principal(subject, own("rollback@example.com"), true, "Rollback developer"),
                            AuthIntentCookie.Intent.login(null, null));
                    createdId.set(persistedId(resolved.account().getId()));
                    throw new IllegalStateException("Provisioning aborted");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Provisioning aborted");

        assertThat(createdId.get()).isPositive();
        assertThat(accountRepository.findById(createdId.get())).isEmpty();
        assertThat(identityRepository.findByAccount_Id(createdId.get())).isEmpty();
    }

    @Test
    void twoIdentitiesSharingOneEmailResolveToSeparateAccounts() {
        seedProvider(own("github-noauth-a"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("gitlab-noauth-b"), LoginProvider.ProviderType.GITLAB);
        String sharedEmail = own("victim@shared.example");

        Account viaGithub = service.resolveOrProvision(
                        own("github-noauth-a"),
                        "gh-subject-victim",
                        principal("gh-subject-victim", sharedEmail, true, "victim"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        // A DIFFERENT provider + subject carrying the SAME verified email — the nOAuth attack
        // shape.
        Account viaGitlab = service.resolveOrProvision(
                        own("gitlab-noauth-b"),
                        "gl-subject-attacker",
                        gitLabUser("gl-subject-attacker", sharedEmail, CONFIRMED),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        // Two distinct accounts: the shared email did NOT fold the second identity into the first.
        assertThat(persistedId(viaGitlab.getId())).isNotEqualTo(persistedId(viaGithub.getId()));
        // A contact email is unique; it never grants the second identity the first account.
        assertThat(viaGithub.getPrimaryEmail()).isEqualTo(sharedEmail);
        assertThat(viaGitlab.getPrimaryEmail()).isNull();
        assertThat(viaGitlab.getPrimaryEmailVerifiedAt()).isNull();
        // Each account owns exactly its own identity link, on its own provider+subject.
        assertThat(identityRepository.findActiveByAccountId(persistedId(viaGithub.getId())))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("gh-subject-victim");
        assertThat(identityRepository.findActiveByAccountId(persistedId(viaGitlab.getId())))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("gl-subject-attacker");
    }

    @Test
    void sameProviderDifferentSubjectSharingOneEmailAlsoSeparates() {
        seedProvider(own("github-samesubj"), LoginProvider.ProviderType.GITHUB);
        String sharedEmail = own("two-accounts@shared.example");

        Account first = service.resolveOrProvision(
                        own("github-samesubj"),
                        "subject-one",
                        principal("subject-one", sharedEmail, true, "one"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        Account second = service.resolveOrProvision(
                        own("github-samesubj"),
                        "subject-two",
                        principal("subject-two", sharedEmail, true, "two"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        // Even within ONE provider, the subject is the key — a shared email never merges subjects.
        assertThat(persistedId(second.getId())).isNotEqualTo(persistedId(first.getId()));
    }

    @Test
    void shouldCreateSeparateAccountsWhenIdentitiesReportTheSameEmailConcurrently() throws Exception {
        seedProvider(own("github-contact-race"), LoginProvider.ProviderType.GITHUB);
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return service.resolveOrProvision(
                                own("github-contact-race"),
                                "contact-one",
                                principal("contact-one", own("shared-contact@example.test"), true, "First"),
                                AuthIntentCookie.Intent.login(null, null))
                        .account();
            });
            var second = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return service.resolveOrProvision(
                                own("github-contact-race"),
                                "contact-two",
                                principal("contact-two", own("SHARED-CONTACT@example.test"), true, "Second"),
                                AuthIntentCookie.Intent.login(null, null))
                        .account();
            });
            var accounts = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
            assertThat(accounts).extracting(Account::getId).doesNotHaveDuplicates();
            assertThat(accounts.stream()
                            .filter(account -> account.getPrimaryEmail() != null)
                            .toList())
                    .hasSize(1);
            assertThat(accounts.stream()
                            .filter(account -> account.getPrimaryEmail() == null)
                            .toList())
                    .singleElement()
                    .satisfies(account ->
                            assertThat(account.getPrimaryEmailVerifiedAt()).isNull());
            assertThat(accounts)
                    .allSatisfy(account -> assertThat(
                                    identityRepository.findActiveByAccountId(persistedId(account.getId())))
                            .hasSize(1));
            assertThat(accounts.stream()
                            .flatMap(account ->
                                    identityRepository.findActiveByAccountId(persistedId(account.getId())).stream())
                            .map(Identity::getProviderId)
                            .distinct())
                    .hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void returningLoginWithSameProviderSubjectResolvesTheSameAccount() {
        seedProvider(own("github-returning"), LoginProvider.ProviderType.GITHUB);

        Account firstLogin = service.resolveOrProvision(
                        own("github-returning"),
                        "returning-subject",
                        principal("returning-subject", own("ada@returning.example"), true, "ada"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        // A second login for the SAME (provider, subject) must reuse the account, not JIT a new one
        // —
        // even though the IdP now reports a different email (people change emails; the link is the
        // key).
        Account secondLogin = service.resolveOrProvision(
                        own("github-returning"),
                        "returning-subject",
                        principal("returning-subject", own("ada-new@returning.example"), true, "ada"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        assertThat(persistedId(secondLogin.getId())).isEqualTo(persistedId(firstLogin.getId()));
        // Idempotent: still exactly one identity link for the account.
        assertThat(identityRepository.findActiveByAccountId(persistedId(firstLogin.getId())))
                .hasSize(1);
    }

    @Test
    void shouldSaveTheVerifiedAddressWhenAMemberSyncCreatedTheAccountFirst() {
        seedProvider(own("github-synced-first"), LoginProvider.ProviderType.GITHUB);
        long accountId = syncMember(own("github-synced-first"), "synced-member");

        signIn(own("github-synced-first"), "synced-member", own("synced@contact.example"), true);

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(account.getPrimaryEmail()).isEqualTo(own("synced@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldSaveTheVerifiedAddressWhenAnAccountSignedInEarlierWithoutOne() {
        seedProvider(own("github-signed-in-before"), LoginProvider.ProviderType.GITHUB);
        long accountId = signIn(own("github-signed-in-before"), "member", own("member@contact.example"), true);
        jdbc.update(
                "UPDATE account SET primary_email = NULL, primary_email_verified_at = NULL WHERE id = ?", accountId);

        signIn(own("github-signed-in-before"), "member", own("member@contact.example"), true);

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("member@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldVerifyTheStoredAddressWhenTheProviderVerifiesTheSameOneLater() {
        seedProvider(own("github-verified-later"), LoginProvider.ProviderType.GITHUB);
        long accountId = signIn(own("github-verified-later"), "member", own("later@contact.example"), false);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmailVerifiedAt())
                .isNull();

        signIn(own("github-verified-later"), "member", own("later@contact.example"), true);
        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("later@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldReplaceAnUnverifiedAddressWithTheOneThatTheProviderVerifies() {
        seedProvider(own("github-verifies-another"), LoginProvider.ProviderType.GITHUB);
        long accountId = signIn(own("github-verifies-another"), "member", own("old@contact.example"), false);

        signIn(own("github-verifies-another"), "member", own("new@contact.example"), false);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isEqualTo(own("old@contact.example"));

        signIn(own("github-verifies-another"), "member", own("new@contact.example"), true);
        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("new@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldReserveOnlyAVerifiedAddress() {
        seedProvider(own("github-reserves"), LoginProvider.ProviderType.GITHUB);
        long claimsIt = signIn(own("github-reserves"), "claims-it", own("owned@contact.example"), false);

        long ownsIt = signIn(own("github-reserves"), "owns-it", own("OWNED@contact.example"), true);
        long reportsItLater = signIn(own("github-reserves"), "reports-it-later", own("owned@contact.example"), false);
        assertThat(signIn(own("github-reserves"), "claims-it", own("owned@contact.example"), true))
                .isEqualTo(claimsIt);

        assertThat(accountRepository.findById(ownsIt).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("OWNED@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
        assertThat(accountRepository.findById(claimsIt).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("owned@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
        });
        assertThat(accountRepository.findById(reportsItLater).orElseThrow().getPrimaryEmail())
                .isNull();
    }

    @Test
    void shouldGiveASyncedMemberTheVerifiedAddressThatAnotherAccountHasUnverified() {
        seedProvider(own("github-held-address"), LoginProvider.ProviderType.GITHUB);
        long holder = signIn(own("github-held-address"), "holder", own("held@contact.example"), false);
        long synced = syncMember(own("github-held-address"), "member");

        assertThat(signIn(own("github-held-address"), "member", own("Held@contact.example"), true))
                .isEqualTo(synced);

        assertThat(accountRepository.findById(synced).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("Held@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
        assertThat(accountRepository.findById(holder).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("held@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
        });
    }

    @Test
    void shouldSaveTheConfirmedAddressOfAGitLabUser() {
        seedProvider(own("gitlab-confirmed"), LoginProvider.ProviderType.GITLAB);
        long synced = syncMember(own("gitlab-confirmed"), "synced");
        long unconfirmed = signInWithGitLab(own("gitlab-confirmed"), "known", own("known@contact.example"), null);
        assertThat(accountRepository.findById(unconfirmed).orElseThrow().getPrimaryEmailVerifiedAt())
                .isNull();

        var signedIn = List.of(
                signInWithGitLab(own("gitlab-confirmed"), "new", own("new@gitlab.example"), CONFIRMED),
                signInWithGitLab(own("gitlab-confirmed"), "synced", own("synced@gitlab.example"), CONFIRMED),
                signInWithGitLab(own("gitlab-confirmed"), "known", own("known@contact.example"), CONFIRMED));

        assertThat(signedIn).element(1).isEqualTo(synced);
        assertThat(signedIn).element(2).isEqualTo(unconfirmed);
        assertThat(accountRepository.findAllById(signedIn))
                .allSatisfy(account ->
                        assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull())
                .extracting(Account::getPrimaryEmail)
                .containsExactlyInAnyOrder(
                        own("new@gitlab.example"), own("synced@gitlab.example"), own("known@contact.example"));
    }

    @Test
    void shouldKeepAccountsApartWhenGitLabConfirmsTheAddressOfAnotherAccount() {
        seedProvider(own("github-owner"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("gitlab-same-address"), LoginProvider.ProviderType.GITLAB);
        long owner = signIn(own("github-owner"), "owner", own("owner@same.example"), true);
        long synced = syncMember(own("gitlab-same-address"), "synced");

        long created = signInWithGitLab(own("gitlab-same-address"), "new", own("Owner@same.example"), CONFIRMED);
        assertThat(signInWithGitLab(own("gitlab-same-address"), "synced", own("owner@same.example"), CONFIRMED))
                .isEqualTo(synced);

        assertThat(List.of(owner, synced, created)).doesNotHaveDuplicates();
        assertThat(accountRepository.findById(owner).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("owner@same.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
        assertThat(identityRepository.findActiveByAccountId(owner))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("owner");
        assertThat(accountRepository.findAllById(List.of(synced, created)))
                .hasSize(2)
                .allSatisfy(account -> {
                    assertThat(account.getPrimaryEmail()).isNull();
                    assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
                });
    }

    @Test
    void shouldKeepTheAddressOfAnAccountWhenTheProviderReportsAnotherOne() {
        seedProvider(own("github-keeps-address"), LoginProvider.ProviderType.GITHUB);
        long accountId = signIn(own("github-keeps-address"), "member", own("first@contact.example"), true);

        signIn(own("github-keeps-address"), "member", own("second@contact.example"), true);

        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isEqualTo(own("first@contact.example"));
    }

    @Test
    void shouldSaveNoAddressOfASyncedMemberThatTheProviderDoesNotVerify() {
        seedProvider(own("github-unverified"), LoginProvider.ProviderType.GITHUB);
        long onGitHub = syncMember(own("github-unverified"), "member");
        signIn(own("github-unverified"), "member", own("unverified@contact.example"), false);
        seedProvider(own("gitlab-unconfirmed"), LoginProvider.ProviderType.GITLAB);
        long onGitLab = syncMember(own("gitlab-unconfirmed"), "member");
        signInWithGitLab(own("gitlab-unconfirmed"), "member", own("unconfirmed@contact.example"), null);

        assertThat(accountRepository.findAllById(List.of(onGitHub, onGitLab)))
                .hasSize(2)
                .allSatisfy(account -> {
                    assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
                    assertThat(account.getPrimaryEmail()).isNull();
                    assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
                });
    }

    @Test
    void shouldSignInASyncedMemberWithoutTheAddressWhenAnotherAccountHasIt() {
        seedProvider(own("github-address-taken"), LoginProvider.ProviderType.GITHUB);
        long owner = signIn(own("github-address-taken"), "owner", own("taken@contact.example"), true);
        long accountId = syncMember(own("github-address-taken"), "member");

        assertThat(signIn(own("github-address-taken"), "member", own("TAKEN@contact.example"), true))
                .isEqualTo(accountId);

        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isNull();
        assertThat(accountRepository.findById(owner).orElseThrow().getPrimaryEmail())
                .isEqualTo(own("taken@contact.example"));
    }

    @Test
    void shouldGiveTheAddressToOneOfTwoSyncedMembersWhoSignInAtTheSameTime() throws Exception {
        seedProvider(own("github-address-race"), LoginProvider.ProviderType.GITHUB);
        long first = syncMember(own("github-address-race"), "first");
        long second = syncMember(own("github-address-race"), "second");

        signInWhileAnotherIsOpen(
                () -> signIn(own("github-address-race"), "first", own("race@contact.example"), true),
                () -> signIn(own("github-address-race"), "second", own("RACE@contact.example"), true));

        assertThat(accountRepository.findAllById(List.of(first, second)))
                .hasSize(2)
                .allSatisfy(account -> assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE))
                .filteredOn(account -> account.getPrimaryEmail() != null)
                .singleElement()
                .satisfies(account -> assertThat(account.getId()).isEqualTo(first));
    }

    @Test
    void shouldSignInTwiceAtTheSameTimeWhileTheAddressBecomesVerified() throws Exception {
        seedProvider(own("github-sign-in-race"), LoginProvider.ProviderType.GITHUB);
        long accountId = signIn(own("github-sign-in-race"), "member", own("twice@contact.example"), false);

        signInWhileAnotherIsOpen(
                () -> signIn(own("github-sign-in-race"), "member", own("twice@contact.example"), true),
                () -> signIn(own("github-sign-in-race"), "member", own("twice@contact.example"), true));

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo(own("twice@contact.example"));
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldClaimASyncedMemberOnceWhenTheFirstSignInArrivesTwiceAtTheSameTime() throws Exception {
        seedProvider(own("github-claim-race"), LoginProvider.ProviderType.GITHUB);
        long accountId = syncMember(own("github-claim-race"), "member");

        signInWhileAnotherIsOpen(
                () -> signIn(own("github-claim-race"), "member", own("claimed@contact.example"), true),
                () -> signIn(own("github-claim-race"), "member", own("claimed@contact.example"), true));

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(account.getPrimaryEmail()).isEqualTo(own("claimed@contact.example"));
        });
    }

    /** The second connect must decide on what the first one stored, not on the owner before it. */
    @ParameterizedTest
    @EnumSource(
            value = LoginProvider.ProviderType.class,
            names = {"GITLAB", "OIDC"})
    void shouldTellTheSecondOfTwoConnectsAtTheSameTimeThatTheIdentityIsConnected(LoginProvider.ProviderType type)
            throws Exception {
        String registration = own("connect-race");
        seedProvider(registration, type);
        long synced = syncMember(registration, "member");
        long first =
                persistedId(accountRepository.saveAndFlush(new Account("First")).getId());
        long second = persistedId(
                accountRepository.saveAndFlush(new Account("Second")).getId());

        signInWhileAnotherIsOpen(() -> connect(registration, type, first), () -> {
            assertThatThrownBy(() -> connect(registration, type, second))
                    .isInstanceOf(AccountLinkConflictException.class);
            return second;
        });

        assertThat(accountRepository.findById(synced)).isEmpty();
        assertThat(identityRepository.findActiveByAccountId(first))
                .singleElement()
                .satisfies(row -> assertThat(row.getProviderUserKey()).isEqualTo("member"));
        assertThat(identityRepository.findByAccount_Id(second)).isEmpty();
    }

    /** A member sync that stores the person first makes the sign-in compare that record, as if it had always been there. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseASignInThatWaitedForTheMemberSyncWhichStoredThePerson(boolean dated) throws Exception {
        seedProvider(own("gitlab-sync-race"), LoginProvider.ProviderType.GITLAB);
        // Resolved before the race, because a new provider commits its namespace on its own.
        var row = loginProviderRepository
                .findByRegistrationId(own("gitlab-sync-race"))
                .orElseThrow();
        long provider = providers.resolveProviderId(row.getType().name(), row.getBaseUrl());
        var attributes = dated
                ? Map.<String, Object>of("id", "member", "created_at", CREATED)
                : Map.<String, Object>of("id", "member");
        var user = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attributes, "id");

        signInWhileAnotherIsOpen(
                () -> {
                    syncMember(own("gitlab-sync-race"), "member");
                    jdbc.update(
                            "UPDATE identity SET linked_at = '2019-01-01T00:00:00Z' WHERE provider_id = ?", provider);
                },
                () -> {
                    assertThatThrownBy(() -> service.resolveOrProvision(
                                    own("gitlab-sync-race"), "member", user, AuthIntentCookie.Intent.login(null, null)))
                            .isInstanceOfSatisfying(
                                    OAuth2AuthenticationException.class,
                                    refusal -> assertThat(refusal.getError().getErrorCode())
                                            .isEqualTo("identity_uncertain"));
                    return 0L;
                });

        assertThat(jdbc.queryForObject(
                        "SELECT a.status FROM account a JOIN identity i ON i.account_id = a.id WHERE i.provider_id = ?",
                        String.class,
                        provider))
                .isEqualTo("UNCLAIMED");
    }

    @Test
    void shouldKeepTheRefusalsOfAnUnclaimedAccountWhenItsIdentityIsLinked() {
        seedProvider(own("github-link-target"), LoginProvider.ProviderType.GITHUB);
        seedProvider(own("github-link-source"), LoginProvider.ProviderType.GITHUB);
        long target = signIn(own("github-link-target"), "owner", own("owner@contact.example"), true);
        long source = syncMember(own("github-link-source"), "member");
        var signedIn = accountRepository.findById(target).orElseThrow();
        signedIn.setAiChoice(AiChoice.CLOUD);
        signedIn.setAiChoiceAt(Instant.parse("2026-01-01T00:00:00Z"));
        accountRepository.saveAndFlush(signedIn);
        var unclaimed = accountRepository.findById(source).orElseThrow();
        unclaimed.setAiChoice(AiChoice.NO_AI);
        unclaimed.setAiChoiceAt(Instant.parse("2026-02-01T00:00:00Z"));
        unclaimed.setFeedbackDeliveryEnabled(false);
        accountRepository.saveAndFlush(unclaimed);

        var result = service.resolveOrProvision(
                own("github-link-source"),
                "member",
                principal("member", own("member@contact.example"), true, "member"),
                AuthIntentCookie.Intent.link(target, null));

        assertThat(result.account().getId()).isEqualTo(target);
        assertThat(accountRepository.findById(source)).isEmpty();
        assertThat(accountRepository.findById(target).orElseThrow()).satisfies(account -> {
            assertThat(account.getAiChoice()).isEqualTo(AiChoice.NO_AI);
            assertThat(account.getAiChoiceAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
            assertThat(account.isFeedbackDeliveryEnabled()).isFalse();
        });
    }

    /** The provider's clock is ahead. A recovery takes a link that is later than its recorded time for another person's. */
    @Test
    void shouldRecordTheStoredDateOfALinkWithTheChoiceThatItRecordsAgain() {
        seedProvider("github-ahead-target", LoginProvider.ProviderType.GITHUB);
        seedProvider("gitlab-ahead-source", LoginProvider.ProviderType.GITLAB);
        long target = signIn("github-ahead-target", "owner", "owner@contact.example", true);
        var signedIn = accountRepository.findById(target).orElseThrow();
        signedIn.setAiChoice(AiChoice.NO_AI);
        signedIn.setAiChoiceAt(Instant.parse("2026-01-01T00:00:00Z"));
        accountRepository.saveAndFlush(signedIn);
        Instant createdAt = Instant.now().plusSeconds(120).truncatedTo(ChronoUnit.SECONDS);
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", "ahead", "username", "ahead", "created_at", createdAt.toString()),
                "id");

        service.resolveOrProvision(
                "gitlab-ahead-source", "ahead", principal, AuthIntentCookie.Intent.link(target, null));

        assertThat(jdbc.queryForList("""
                SELECT i.value->>'linkedAt'
                FROM privacy_journal j, jsonb_array_elements(j.refs->'identities') i
                WHERE j.kind = 'AI_CHOICE_NARROWED' AND j.refs->>'accountId' = ? AND i.value->>'subject' = 'ahead'
                """, String.class, Long.toString(target))).containsExactly(createdAt.toString());
    }

    @Test
    void shouldTakeNoAddressFromALinkedSlackIdentity() {
        seedProvider(own("slack-address"), LoginProvider.ProviderType.SLACK);
        long accountId = persistedId(
                accountRepository.saveAndFlush(new Account("Member")).getId());
        var slackUser = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", "U1", "team_id", "T1", "email", own("slack@contact.example"), "email_verified", true),
                "id");

        // The first callback links the identity and the second finds the link.
        for (int callback = 0; callback < 2; callback++) {
            service.resolveOrProvision(
                    own("slack-address"), "U1", slackUser, AuthIntentCookie.Intent.link(accountId, null));
        }

        assertThat(identityRepository.findActiveByAccountId(accountId)).hasSize(1);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isNull();
    }

    @Test
    void deletingAccountCannotAttachANewNativeIdentityOrUpdateAnExistingLink() {
        seedProvider(own("github-deleting"), LoginProvider.ProviderType.GITHUB);
        Account account = service.resolveOrProvision(
                        own("github-deleting"),
                        "original-native-subject",
                        principal("original-native-subject", own("contact@example.test"), true, "display"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        long accountId = persistedId(account.getId());
        account.startDeletion(Instant.now());
        accountRepository.saveAndFlush(account);

        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        own("github-deleting"),
                        "new-native-subject",
                        principal("new-native-subject", own("contact@example.test"), true, "display"),
                        AuthIntentCookie.Intent.link(accountId, null)))
                .isInstanceOf(OAuth2AuthenticationException.class);
        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        own("github-deleting"),
                        "original-native-subject",
                        principal("original-native-subject", own("contact@example.test"), true, "display"),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(identityRepository.findActiveByAccountId(accountId))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("original-native-subject");
    }

    @Test
    void shouldRefuseAReturningLoginWithTheBlockedCodeWhenAnAdminBlockedTheAccount() {
        seedProvider(own("github-blocked"), LoginProvider.ProviderType.GITHUB);
        Account account = service.resolveOrProvision(
                        own("github-blocked"),
                        "blocked-subject",
                        principal("blocked-subject", own("blocked@example.test"), true, "blocked"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        account.block();
        accountRepository.saveAndFlush(account);

        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        own("github-blocked"),
                        "blocked-subject",
                        principal("blocked-subject", own("blocked@example.test"), true, "blocked"),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception -> assertThat(exception.getError().getErrorCode())
                                .isEqualTo(AccountProvisioningService.ACCOUNT_BLOCKED));
        assertThat(accountRepository.findById(persistedId(account.getId())))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(Account.Status.BLOCKED);
    }

    /**
     * A registration cached before another server made the row OIDC can complete a callback with another type's
     * user. It is no ID token of the row's issuer, so it keys no subject into the issuer's namespace.
     */
    @Test
    void shouldRefuseACallbackOnAnOidcRowWhoseUserIsNoIdTokenOfItsIssuer() {
        seedProvider(own("school-stale"), LoginProvider.ProviderType.OIDC);

        assertThatThrownBy(() -> service.resolveOrProvision(
                        own("school-stale"),
                        "123",
                        principal("123", own("stale@example.test"), true, "stale"),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("invalid_issuer"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_provider WHERE type='OIDC' AND server_url=?",
                        Long.class,
                        "https://" + own("school-stale") + ".example"))
                .isZero();
    }

    @Test
    void shouldRefuseAnIdTokenOfAnotherIssuerOnAnOidcRow() {
        seedProvider(own("school-other"), LoginProvider.ProviderType.OIDC);
        var token = new OidcIdToken(
                "id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("iss", "https://elsewhere.example/realms/school", "sub", own("other-issuer")));
        var principal = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), token, "sub");

        assertThatThrownBy(() -> service.resolveOrProvision(
                        own("school-other"), own("other-issuer"), principal, AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("invalid_issuer"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, own("other-issuer")))
                .isZero();
    }

    /** Another server replaces the row under the same registration id after the callback authenticated. */
    @Test
    void shouldRefuseASignInWhoseProviderRowWasReplacedByAnotherTypeAfterItAuthenticated() {
        seedProvider(own("bound-replaced"), LoginProvider.ProviderType.OIDC);
        String authenticated = rowVersion(own("bound-replaced"));
        loginProviderRepository.delete(loginProviderRepository
                .findByRegistrationId(own("bound-replaced"))
                .orElseThrow());
        seedProvider(own("bound-replaced"), LoginProvider.ProviderType.GITLAB);
        String subject = Long.toString(Unique.id());
        OAuth2User principal = principal(subject, own("replaced@example.test"), true, "replaced");

        assertThatThrownBy(() -> bound(own("bound-replaced"), authenticated, principal, subject))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("provider_changed"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, subject))
                .isZero();
    }

    /** An admin edits the row in place after the callback authenticated; a new sign-in then works. */
    @Test
    void shouldRefuseASignInWhoseProviderRowWasEditedAfterItAuthenticatedAndAcceptTheRetry() {
        seedProvider(own("bound-edited"), LoginProvider.ProviderType.OIDC);
        String authenticated = rowVersion(own("bound-edited"));
        LoginProvider row = loginProviderRepository
                .findByRegistrationId(own("bound-edited"))
                .orElseThrow();
        row.setDisplayName("Renamed");
        loginProviderRepository.saveAndFlush(row);
        var token = new OidcIdToken(
                "id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("iss", "https://" + own("bound-edited") + ".example", "sub", own("edited-subject")));
        OAuth2User principal = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), token, "sub");

        assertThatThrownBy(() -> bound(own("bound-edited"), authenticated, principal, own("edited-subject")))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, own("edited-subject")))
                .isZero();

        bound(own("bound-edited"), rowVersion(own("bound-edited")), principal, own("edited-subject"));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, own("edited-subject")))
                .isOne();
    }

    /** The same check covers GitHub and GitLab, whose rows an admin can change during a sign-in too. */
    @Test
    void shouldRefuseAGitHubSignInWhoseProviderRowChangedAfterItAuthenticated() {
        seedProvider(own("bound-github"), LoginProvider.ProviderType.GITHUB);
        String authenticated = rowVersion(own("bound-github"));
        LoginProvider row = loginProviderRepository
                .findByRegistrationId(own("bound-github"))
                .orElseThrow();
        row.setClientId("another-client-id");
        loginProviderRepository.saveAndFlush(row);

        assertThatThrownBy(() -> bound(
                        own("bound-github"),
                        authenticated,
                        principal(own("gh-bound"), own("bound@example.test"), true, "bound"),
                        own("gh-bound")))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, own("gh-bound")))
                .isZero();
    }

    private String own(String name) {
        return prefix + name;
    }

    private String rowVersion(String registrationId) {
        return loginProviderRepository
                .findByRegistrationId(registrationId)
                .orElseThrow()
                .registrationVersion();
    }

    private AccountProvisioningService.ProvisionResult bound(
            String registrationId, String authenticatedVersion, OAuth2User principal, String subject) {
        var token = new ProviderBoundToken(principal, principal.getAuthorities(), registrationId, authenticatedVersion);
        return providerBinding.provision(
                token,
                () -> service.resolveOrProvision(
                        registrationId, subject, principal, AuthIntentCookie.Intent.login(null, null)));
    }

    /** A member sync names the person before the first sign-in. */
    private long syncMember(String registrationId, String subject) {
        var row = loginProviderRepository.findByRegistrationId(registrationId).orElseThrow();
        long providerId = providers.resolveProviderId(row.getType().name(), row.getBaseUrl());
        return people.ensureHuman(new PersonIdentity(providerId, subject, null), "Synced member")
                .requireAccountId();
    }

    private long signIn(String registrationId, String subject, String email, boolean emailVerified) {
        return persistedId(service.resolveOrProvision(
                        registrationId,
                        subject,
                        principal(subject, email, emailVerified, "member"),
                        AuthIntentCookie.Intent.login(null, null))
                .account()
                .getId());
    }

    private long signInWithGitLab(String registrationId, String subject, String email, @Nullable String confirmedAt) {
        return persistedId(service.resolveOrProvision(
                        registrationId,
                        subject,
                        gitLabUser(subject, email, confirmedAt),
                        AuthIntentCookie.Intent.login(null, null))
                .account()
                .getId());
    }

    /**
     * The fields of GitLab's {@code GET /api/v4/user} that describe the person and the address, read from JSON: the date
     * of an unconfirmed person is null in it, not absent.
     */
    private static OAuth2User gitLabUser(String subject, String email, @Nullable String confirmedAt) {
        String answer = JsonMapper.shared()
                .createObjectNode()
                .put("id", subject)
                .put("username", "member")
                .put("created_at", CREATED)
                .put("email", email)
                .put("confirmed_at", confirmedAt)
                .toString();
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                JsonMapper.shared().readValue(answer, new TypeReference<Map<String, Object>>() {}),
                "id");
    }

    private void connect(String registrationId, LoginProvider.ProviderType type, long account) {
        OAuth2User user = principal("member", own("member@contact.example"), true, "member");
        if (type == LoginProvider.ProviderType.OIDC) {
            var idToken = new OidcIdToken(
                    "id-token",
                    Instant.now(),
                    Instant.now().plusSeconds(300),
                    Map.of("iss", "https://" + registrationId + ".example", "sub", "member"));
            user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken, "sub");
        }
        service.resolveOrProvision(registrationId, "member", user, AuthIntentCookie.Intent.link(account, null));
    }

    /** Starts the second sign-in while the first is uncommitted, and commits the first once the second waits for it. */
    private void signInWhileAnotherIsOpen(Runnable first, Callable<Long> second) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var waiting = new TransactionTemplate(transactions).execute(status -> {
                first.run();
                accountRepository.flush();
                var session = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                var attempt = executor.submit(second);
                await().atMost(30, TimeUnit.SECONDS)
                        .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                session)));
                return attempt;
            });
            assertNotNull(waiting);
            waiting.get(30, TimeUnit.SECONDS);
        }
    }

    private void seedProvider(String registrationId, LoginProvider.ProviderType type) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setDisplayName(registrationId);
        // A baseUrl unique per registrationId keeps both uq_login_provider_type_base_url and the
        // git_provider (type, server_url) key collision-free across the tests in this class.
        provider.setBaseUrl("https://" + registrationId + ".example");
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes("read:user");
        loginProviderRepository.save(provider);
    }

    private static OAuth2User principal(String subject, String email, boolean emailVerified, String login) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of(
                        "id", subject,
                        "login", login,
                        "email", email,
                        "email_verified", emailVerified,
                        "created_at", CREATED),
                "id");
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
