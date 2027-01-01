package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderClientRegistrationRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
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
    @Autowired
    private VerifiedAccountAbsorption absorption;


    private static final String CONFIRMED = "2026-01-02T03:04:05.678Z";

    /** Older than every record that these tests store. */
    private static final String CREATED = "2020-01-01T00:00:00Z";

    private static final String EXTENSION_ID = "ijkajblcbajjpjbknfgdiiiljipafiko";
    private static final String EXTENSION_CALLBACK = "https://" + EXTENSION_ID + ".chromiumapp.org/callback";
    private static final String EXTENSION_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    @Autowired
    private FirstAdministrator firstAdministrator;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private HephaestusAuthSuccessHandler handler;

    @Autowired
    private AuthProperties auth;

    @Autowired
    private LoginProviderClientRegistrationRepository registrations;

    private LoginProvider figma() {
        seedProvider("figma", LoginProvider.ProviderType.FIGMA);
        return loginProviderRepository.findByRegistrationId("figma").orElseThrow();
    }

    private MockHttpServletResponse signIn(LoginProvider row, String subject) throws Exception {
        var principal = new LinkedAccountPrincipal(subject, "Transient handle");
        var token = new ProviderBoundToken(
                principal, principal.getAuthorities(), row.getRegistrationId(), rowVersion(row.getRegistrationId()));
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token);
        return response;
    }

    private Map<String, @Nullable Object> signInRows() {
        return jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM account) AS accounts, (SELECT count(*) FROM identity) AS identities,
                       (SELECT count(*) FROM integration_server) AS providers, (SELECT count(*) FROM auth_event) AS events,
                       (SELECT count(*) FROM issued_jwt) AS sessions,
                       (SELECT count(*) FROM client_sign_in_handoff) AS handoffs,
                       (SELECT count(*) FROM client_session) AS clients
                """);
    }

    @Test
    void shouldRefuseAnUnknownFigmaSubjectWithoutCreatingAnything() throws Exception {
        var row = figma();
        var before = signInRows();
        var response = signIn(row, "unlinked");
        assertThat(response.getRedirectedUrl()).endsWith("/auth/error?code=no_account");
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(signInRows()).isEqualTo(before);
    }

    @Test
    void shouldSignInTheLinkedAccountOnlyWhileTheInstanceAppIsEnabled() throws Exception {
        var row = figma();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing")).getId());
        var principal = new LinkedAccountPrincipal("stable-id", "Old handle");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        row.setEnabled(false);
        row = loginProviderRepository.saveAndFlush(row);
        assertThat(registrations.listRegistrations())
                .extracting(r -> r.getRegistrationId())
                .doesNotContain("figma");
        var before = signInRows();
        assertThat(signIn(row, "stable-id").getCookie(auth.cookieName())).isNull();
        assertThat(signInRows()).isEqualTo(before);
        row.setEnabled(true);
        row = loginProviderRepository.saveAndFlush(row);
        assertThat(registrations.listRegistrations())
                .extracting(r -> r.getRegistrationId())
                .contains("figma");
        assertThat(signIn(row, "stable-id").getCookie(auth.cookieName())).isNotNull();
        assertThat(jdbc.queryForList("SELECT account_id FROM issued_jwt", Long.class))
                .containsExactly(account);
        var after = signInRows();
        assertThat(signIn(row, "unlinked").getRedirectedUrl()).endsWith("/auth/error?code=no_account");
        assertThat(signInRows()).isEqualTo(after);
    }

    @Test
    void shouldRollBackTheIdentityTouchWhenSessionIssuanceFails() throws Exception {
        var row = figma();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing")).getId());
        var principal = new LinkedAccountPrincipal("stable-id", "Member");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        jdbc.update("UPDATE identity SET last_login_at = NULL WHERE account_id = ?", account);
        var token = new ProviderBoundToken(
                principal, principal.getAuthorities(), row.getRegistrationId(), rowVersion("figma"));
        var response = new MockHttpServletResponse();
        // The issuer reads the user agent while it constructs the session row, after provisioning has touched the link.
        var request = new MockHttpServletRequest() {
            @Override
            public @Nullable String getHeader(String name) {
                if ("User-Agent".equals(name)) throw new IllegalStateException("Session unavailable");
                return super.getHeader(name);
            }
        };
        handler.onAuthenticationSuccess(request, response, token);
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(response.getRedirectedUrl()).endsWith("/auth/error?code=connection_failed");
        assertThat(identityRepository.findByAccount_Id(account))
                .singleElement()
                .satisfies(link -> assertThat(link.getLastLoginAt()).isNull());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issued_jwt", Long.class))
                .isZero();
    }

    @Test
    void shouldRejectAWorkspaceAppCallbackEvenWithTheSameSubject() throws Exception {
        figma();
        // A real, enabled row of the same type with the pinned scopes. Only the instance app is approved.
        seedProvider("workspace-app", LoginProvider.ProviderType.FIGMA, "https://workspace-app.example");
        var workspaceApp =
                loginProviderRepository.findByRegistrationId("workspace-app").orElseThrow();
        workspaceApp.setScopes("current_user:read file_content:read file_versions:read");
        workspaceApp = loginProviderRepository.saveAndFlush(workspaceApp);
        assertThat(workspaceApp.isEnabled()).isTrue();
        assertThat(registrations.isApproved(workspaceApp)).isFalse();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing")).getId());
        var principal = new LinkedAccountPrincipal("stable-id", "Member");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        var before = signInRows();
        var token = new ProviderBoundToken(
                principal, principal.getAuthorities(), "workspace-app", rowVersion("workspace-app"));
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token);
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(response.getRedirectedUrl()).endsWith("/auth/error?code=unknown_provider");
        assertThat(signInRows()).isEqualTo(before);
    }

    @Test
    void shouldHandOffAFigmaSignInToTheInstalledClientWithoutASessionCookie(@Autowired AuthIntentCookie intentCookie)
            throws Exception {
        var row = figma();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Extension user")).getId());
        var principal = new LinkedAccountPrincipal("handoff-id", "Old handle");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        var intent = new MockHttpServletResponse();
        intentCookie.write(
                intent,
                AuthIntentCookie.Intent.client(new AuthIntentCookie.Intent.ClientRequest(
                        EXTENSION_ID, EXTENSION_CALLBACK, EXTENSION_CHALLENGE, "state-1")));
        var request = new MockHttpServletRequest();
        request.setCookies(intent.getCookies());
        var token = new ProviderBoundToken(
                principal, principal.getAuthorities(), row.getRegistrationId(), rowVersion(row.getRegistrationId()));
        var response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(request, response, token);

        assertThat(response.getRedirectedUrl())
                .startsWith(EXTENSION_CALLBACK + "?code=")
                .endsWith("&state=state-1");
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM client_sign_in_handoff WHERE account_id = ?", Long.class, account))
                .isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issued_jwt WHERE account_id = ?", Long.class, account))
                .isZero();
    }

    @Test
    void shouldCreateOneAccountWhenTwoFirstFigmaSignInsShareAnId(
            @Autowired AccountJitCreator creator,
            @Autowired Removals removals,
            @Autowired ApplicationEventPublisher events,
            @Autowired VerifiedEmailResolver emails)
            throws Exception {
        figma();
        var enabled = creatingFigmaAccounts(creator, removals, events, emails, List.of());
        var subject = "racing-" + UUID.randomUUID();
        var version = rowVersion("figma");
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var attempts = List.of(
                    executor.submit(
                            OrganizationJobs.captureCall(() -> firstFigmaSignIn(enabled, subject, version, start))),
                    executor.submit(
                            OrganizationJobs.captureCall(() -> firstFigmaSignIn(enabled, subject, version, start))));
            var first = attempts.get(0).get(30, TimeUnit.SECONDS);
            var second = attempts.get(1).get(30, TimeUnit.SECONDS);
            assertThat(persistedId(second.getId())).isEqualTo(persistedId(first.getId()));
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM identity WHERE provider_user_key = ?", Long.class, subject))
                    .isOne();
            assertThat(identityRepository.findByAccount_Id(persistedId(first.getId())))
                    .singleElement()
                    .satisfies(identity ->
                            assertThat(identity.getProviderUserKey()).isEqualTo(subject));
        } finally {
            executor.shutdownNow();
        }
    }

    private Account firstFigmaSignIn(
            AccountProvisioningService creating, String subject, String version, CyclicBarrier start) throws Exception {
        var principal = new LinkedAccountPrincipal(subject, "Transient");
        var token = new ProviderBoundToken(principal, principal.getAuthorities(), "figma", version);
        start.await(10, TimeUnit.SECONDS);
        return providerBinding
                .provision(token, () -> creating.resolveOrProvision("figma", subject, principal, null))
                .account();
    }

    /** The service as an operator that allows account creation configures it. */
    private AccountProvisioningService creatingFigmaAccounts(
            AccountJitCreator creator,
            Removals removals,
            ApplicationEventPublisher events,
            VerifiedEmailResolver emails,
            List<String> bootstrapAdmins) {
        var seed = new AuthProperties.LoginProviderSeed(
                LoginProvider.ProviderType.FIGMA, "https://www.figma.com", "client", "secret", "Figma", true);
        return new AccountProvisioningService(
                accountRepository,
                identityRepository,
                providers,
                loginProviderRepository,
                emails,
                creator,
                new AdminBootstrapPolicy(AuthPropertiesFixture.withBootstrap(bootstrapAdmins, "")),
                Clock.systemUTC(),
                events,
                removals,
                people,
                absorption,
                AuthPropertiesFixture.withLoginProviders(Map.of("figma", seed)),
                firstAdministrator);
    }

    @Test
    void shouldCreateOnlyWithPermissionAndBootstrapBySubjectAlone(
            @Autowired AccountJitCreator creator,
            @Autowired Removals removals,
            @Autowired ApplicationEventPublisher events,
            @Autowired VerifiedEmailResolver emails) {
        figma();
        var enabled =
                creatingFigmaAccounts(creator, removals, events, emails, List.of("figma:@Transient", "figma:admin-id"));
        for (String id : List.of("regular-id", "admin-id")) {
            var principal = new LinkedAccountPrincipal(id, "Transient");
            var token = new ProviderBoundToken(principal, principal.getAuthorities(), "figma", rowVersion("figma"));
            var account = providerBinding
                    .provision(token, () -> enabled.resolveOrProvision("figma", id, principal, null))
                    .account();
            assertThat(account.getAppRole())
                    .isEqualTo(id.equals("admin-id") ? Account.AppRole.APP_ADMIN : Account.AppRole.USER);
            assertThat(account.getPrimaryEmail()).isNull();
            assertThat(identityRepository.findByAccount_Id(persistedId(account.getId())))
                    .singleElement()
                    .satisfies(identity -> {
                        assertThat(identity.getProviderUserKey()).isEqualTo(id);
                        assertThat(identity.getProviderTeamId()).isEmpty();
                        assertThat(identity.getIdentifier()).isNull();
                    });
            assertThat(jdbc.queryForObject("""
                    SELECT row_to_json(i)::text || row_to_json(a)::text
                    FROM identity i JOIN account a ON a.id = i.account_id WHERE a.id = ?
                    """, String.class, account.getId()))
                    .doesNotContain("Transient", "private@example.test", "https://example.test/portrait");
        }
    }

    @Test
    void shouldLinkOnlyTheStableFigmaSubjectToTheAuthenticatedAccount() {
        seedProvider("figma", LoginProvider.ProviderType.FIGMA);
        long target = persistedId(
                accountRepository.saveAndFlush(new Account("Existing member")).getId());
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of(
                        "id",
                        "figma-42",
                        "name",
                        "Temporary handle",
                        "email",
                        "private@example.test",
                        "img_url",
                        "https://example.test/portrait",
                        "team_id",
                        "ignored"),
                "id");
        var result = service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(target, null));
        assertThat(result.identityLinked()).isTrue();
        assertThat(identityRepository.findByAccount_Id(target)).singleElement().satisfies(row -> {
            assertThat(row.getProviderUserKey()).isEqualTo("figma-42");
            assertThat(row.getProviderTeamId()).isEmpty();
            assertThat(row.getIdentifier()).isNull();
            assertThat(row.getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL);
        });
        assertThat(jdbc.queryForObject("""
                SELECT row_to_json(i)::text || row_to_json(a)::text
                FROM identity i JOIN account a ON a.id = i.account_id WHERE a.id = ?
                """, String.class, target))
                .doesNotContain("private@example.test", "https://example.test/portrait", "Temporary handle");
        var firstLink = identityRepository.findByAccount_Id(target).getFirst();
        firstLink.setDisabledAt(Instant.EPOCH);
        identityRepository.saveAndFlush(firstLink);
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "figma",
                        principal.getName(),
                        new LinkedAccountPrincipal(principal.getName(), "Temporary handle"),
                        null))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("no_account"));
        var reconnected = service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(target, null));
        assertThat(reconnected.linkedIdentityId()).isEqualTo(firstLink.getId());
        assertThat(identityRepository.findActiveByAccountId(target))
                .singleElement()
                .satisfies(row -> assertThat(row.getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL));
        var second = new DefaultOAuth2User(principal.getAuthorities(), Map.of("id", "figma-43"), "id");
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "figma", second.getName(), second, AuthIntentCookie.Intent.link(target, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("provider_already_linked"));
        assertThat(identityRepository.findByAccount_Id(target))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("figma-42");
        long other = persistedId(
                accountRepository.saveAndFlush(new Account("Another member")).getId());
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(other, null)))
                .isInstanceOf(AccountLinkConflictException.class);
        assertThat(identityRepository.findByAccount_Id(other)).isEmpty();
    }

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
    void shouldMoveTheKeptPlacesWhenAnUnclaimedSlackIdentityCompletesLinkSignIn() {
        String registration = "slack-claim-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.SLACK);
        long provider = providers.resolveServerId("SLACK", "https://" + registration + ".example");
        String subject = "U" + UUID.randomUUID().toString().substring(0, 8);
        var identity = new PersonIdentity(provider, subject, "T1");
        long source = people.ensureHuman(identity, "Slack developer").requireAccountId();
        long target = persistedId(accountRepository
                .saveAndFlush(new Account("Claiming developer"))
                .getId());
        long workspace = persistedId(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("claim-" + UUID.randomUUID()))
                .getId());
        String place = "https://slack.example/" + UUID.randomUUID();
        // Row security hides the table from a connection without its workspace.
        var owner = RealAuthDatasource.ownerJdbc();
        owner.update("""
                INSERT INTO feedback_copy_location (workspace_id, copy_id, locator, recorded_at, person_account_id)
                VALUES (?, gen_random_uuid(), ?, now(), ?)
                """, workspace, place, source);
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", subject, "team_id", "T1"), "id");

        var result = service.resolveOrProvision(
                registration, subject, principal, AuthIntentCookie.Intent.link(target, null));

        assertThat(result.identityLinked()).isTrue();
        assertThat(result.account().getId()).isEqualTo(target);
        assertThat(owner.queryForObject(
                        "SELECT person_account_id FROM feedback_copy_location WHERE locator = ?", Long.class, place))
                .isEqualTo(target);
        assertThat(accountRepository.findById(source)).isEmpty();
    }

    @Test
    void shouldReleaseOnlyTheVerifiedSlackTeamAndKeepTheDisconnectIfLinkingFails() {
        String registration = "slack-relink-" + UUID.randomUUID();
        seedProvider(registration, LoginProvider.ProviderType.SLACK);
        long provider = providers.resolveServerId("SLACK", "https://" + registration + ".example");
        long first =
                persistedId(accountRepository.saveAndFlush(new Account("First")).getId());
        var second = accountRepository.saveAndFlush(new Account("Second"));
        long target = persistedId(second.getId());
        String subject = "U" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO identity (account_id, server_id, provider_user_key, provider_team_id, linked_via, disabled_at)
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
                            principal(subject, "rollback@example.com", true, "Rollback developer"),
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
        seedProvider("github-noauth-a", LoginProvider.ProviderType.GITHUB);
        seedProvider("gitlab-noauth-b", LoginProvider.ProviderType.GITLAB);
        String sharedEmail = "victim@shared.example";

        Account viaGithub = service.resolveOrProvision(
                        "github-noauth-a",
                        "gh-subject-victim",
                        principal("gh-subject-victim", sharedEmail, true, "victim"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        // A DIFFERENT provider + subject carrying the SAME verified email — the nOAuth attack
        // shape.
        Account viaGitlab = service.resolveOrProvision(
                        "gitlab-noauth-b",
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

    /** Each GitLab server counts its users from one, so the same number names another person at each of them. */
    @Test
    void shouldSignInADifferentPersonAtEachGitLabServerForTheSameUserId() {
        seedProvider("gitlab-server-one", LoginProvider.ProviderType.GITLAB);
        seedProvider("gitlab-server-two", LoginProvider.ProviderType.GITLAB);
        var accounts = new HashMap<String, Long>();
        for (String server : List.of("gitlab-server-one", "gitlab-server-two", "gitlab-server-one")) {
            long account = persistedId(service.resolveOrProvision(
                            server,
                            "4711",
                            gitLabUser("4711", server + "@people.example", CONFIRMED),
                            AuthIntentCookie.Intent.login(null, null))
                    .account()
                    .getId());
            assertThat(accounts.getOrDefault(server, account)).isEqualTo(account);
            accounts.put(server, account);
        }

        assertThat(accounts.values()).doesNotHaveDuplicates().hasSize(2);
    }

    @Test
    void sameProviderDifferentSubjectSharingOneEmailAlsoSeparates() {
        seedProvider("github-samesubj", LoginProvider.ProviderType.GITHUB);
        String sharedEmail = "two-accounts@shared.example";

        Account first = service.resolveOrProvision(
                        "github-samesubj",
                        "subject-one",
                        principal("subject-one", sharedEmail, true, "one"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        Account second = service.resolveOrProvision(
                        "github-samesubj",
                        "subject-two",
                        principal("subject-two", sharedEmail, true, "two"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        // Even within ONE provider, the subject is the key — a shared email never merges subjects.
        assertThat(persistedId(second.getId())).isNotEqualTo(persistedId(first.getId()));
    }

    @Test
    void shouldCreateSeparateAccountsWhenIdentitiesReportTheSameEmailConcurrently() throws Exception {
        seedProvider("github-contact-race", LoginProvider.ProviderType.GITHUB);
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(OrganizationJobs.captureCall(() -> {
                start.await(10, TimeUnit.SECONDS);
                return service.resolveOrProvision(
                                "github-contact-race",
                                "contact-one",
                                principal("contact-one", "shared-contact@example.test", true, "First"),
                                AuthIntentCookie.Intent.login(null, null))
                        .account();
            }));
            var second = executor.submit(OrganizationJobs.captureCall(() -> {
                start.await(10, TimeUnit.SECONDS);
                return service.resolveOrProvision(
                                "github-contact-race",
                                "contact-two",
                                principal("contact-two", "SHARED-CONTACT@example.test", true, "Second"),
                                AuthIntentCookie.Intent.login(null, null))
                        .account();
            }));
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
                            .map(Identity::getServerId)
                            .distinct())
                    .hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void returningLoginWithSameProviderSubjectResolvesTheSameAccount() {
        seedProvider("github-returning", LoginProvider.ProviderType.GITHUB);

        Account firstLogin = service.resolveOrProvision(
                        "github-returning",
                        "returning-subject",
                        principal("returning-subject", "ada@returning.example", true, "ada"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        // A second login for the SAME (provider, subject) must reuse the account, not JIT a new one
        // —
        // even though the IdP now reports a different email (people change emails; the link is the
        // key).
        Account secondLogin = service.resolveOrProvision(
                        "github-returning",
                        "returning-subject",
                        principal("returning-subject", "ada-new@returning.example", true, "ada"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();

        assertThat(persistedId(secondLogin.getId())).isEqualTo(persistedId(firstLogin.getId()));
        // Idempotent: still exactly one identity link for the account.
        assertThat(identityRepository.findActiveByAccountId(persistedId(firstLogin.getId())))
                .hasSize(1);
    }

    @Test
    void shouldSaveTheVerifiedAddressWhenAMemberSyncCreatedTheAccountFirst() {
        seedProvider("github-synced-first", LoginProvider.ProviderType.GITHUB);
        long accountId = syncMember("github-synced-first", "synced-member");

        signIn("github-synced-first", "synced-member", "synced@contact.example", true);

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(account.getPrimaryEmail()).isEqualTo("synced@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldSaveTheVerifiedAddressWhenAnAccountSignedInEarlierWithoutOne() {
        seedProvider("github-signed-in-before", LoginProvider.ProviderType.GITHUB);
        long accountId = signIn("github-signed-in-before", "member", "member@contact.example", true);
        jdbc.update(
                "UPDATE account SET primary_email = NULL, primary_email_verified_at = NULL WHERE id = ?", accountId);

        signIn("github-signed-in-before", "member", "member@contact.example", true);

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("member@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldVerifyTheStoredAddressWhenTheProviderVerifiesTheSameOneLater() {
        seedProvider("github-verified-later", LoginProvider.ProviderType.GITHUB);
        long accountId = signIn("github-verified-later", "member", "later@contact.example", false);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmailVerifiedAt())
                .isNull();

        signIn("github-verified-later", "member", "later@contact.example", true);
        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("later@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldReplaceAnUnverifiedAddressWithTheOneThatTheProviderVerifies() {
        seedProvider("github-verifies-another", LoginProvider.ProviderType.GITHUB);
        long accountId = signIn("github-verifies-another", "member", "old@contact.example", false);

        signIn("github-verifies-another", "member", "new@contact.example", false);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isEqualTo("old@contact.example");

        signIn("github-verifies-another", "member", "new@contact.example", true);
        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("new@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldReserveOnlyAVerifiedAddress() {
        seedProvider("github-reserves", LoginProvider.ProviderType.GITHUB);
        long claimsIt = signIn("github-reserves", "claims-it", "owned@contact.example", false);

        long ownsIt = signIn("github-reserves", "owns-it", "OWNED@contact.example", true);
        long reportsItLater = signIn("github-reserves", "reports-it-later", "owned@contact.example", false);
        assertThat(signIn("github-reserves", "claims-it", "owned@contact.example", true))
                .isEqualTo(claimsIt);

        assertThat(accountRepository.findById(ownsIt).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("OWNED@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
        assertThat(accountRepository.findById(claimsIt).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("owned@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
        });
        assertThat(accountRepository.findById(reportsItLater).orElseThrow().getPrimaryEmail())
                .isNull();
    }

    @Test
    void shouldGiveASyncedMemberTheVerifiedAddressThatAnotherAccountHasUnverified() {
        seedProvider("github-held-address", LoginProvider.ProviderType.GITHUB);
        long holder = signIn("github-held-address", "holder", "held@contact.example", false);
        long synced = syncMember("github-held-address", "member");

        assertThat(signIn("github-held-address", "member", "Held@contact.example", true))
                .isEqualTo(synced);

        assertThat(accountRepository.findById(synced).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("Held@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
        assertThat(accountRepository.findById(holder).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("held@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNull();
        });
    }

    @Test
    void shouldSaveTheConfirmedAddressOfAGitLabUser() {
        seedProvider("gitlab-confirmed", LoginProvider.ProviderType.GITLAB);
        long synced = syncMember("gitlab-confirmed", "synced");
        long unconfirmed = signInWithGitLab("gitlab-confirmed", "known", "known@contact.example", null);
        assertThat(accountRepository.findById(unconfirmed).orElseThrow().getPrimaryEmailVerifiedAt())
                .isNull();

        var signedIn = List.of(
                signInWithGitLab("gitlab-confirmed", "new", "new@gitlab.example", CONFIRMED),
                signInWithGitLab("gitlab-confirmed", "synced", "synced@gitlab.example", CONFIRMED),
                signInWithGitLab("gitlab-confirmed", "known", "known@contact.example", CONFIRMED));

        assertThat(signedIn).element(1).isEqualTo(synced);
        assertThat(signedIn).element(2).isEqualTo(unconfirmed);
        assertThat(accountRepository.findAllById(signedIn))
                .allSatisfy(account ->
                        assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull())
                .extracting(Account::getPrimaryEmail)
                .containsExactlyInAnyOrder("new@gitlab.example", "synced@gitlab.example", "known@contact.example");
    }

    @Test
    void shouldKeepAccountsApartWhenGitLabConfirmsTheAddressOfAnotherAccount() {
        seedProvider("github-owner", LoginProvider.ProviderType.GITHUB);
        seedProvider("gitlab-same-address", LoginProvider.ProviderType.GITLAB);
        long owner = signIn("github-owner", "owner", "owner@same.example", true);
        long synced = syncMember("gitlab-same-address", "synced");

        long created = signInWithGitLab("gitlab-same-address", "new", "Owner@same.example", CONFIRMED);
        assertThat(signInWithGitLab("gitlab-same-address", "synced", "owner@same.example", CONFIRMED))
                .isEqualTo(synced);

        assertThat(List.of(owner, synced, created)).doesNotHaveDuplicates();
        assertThat(accountRepository.findById(owner).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("owner@same.example");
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
        seedProvider("github-keeps-address", LoginProvider.ProviderType.GITHUB);
        long accountId = signIn("github-keeps-address", "member", "first@contact.example", true);

        signIn("github-keeps-address", "member", "second@contact.example", true);

        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isEqualTo("first@contact.example");
    }

    @Test
    void shouldSaveNoAddressOfASyncedMemberThatTheProviderDoesNotVerify() {
        seedProvider("github-unverified", LoginProvider.ProviderType.GITHUB);
        long onGitHub = syncMember("github-unverified", "member");
        signIn("github-unverified", "member", "unverified@contact.example", false);
        seedProvider("gitlab-unconfirmed", LoginProvider.ProviderType.GITLAB);
        long onGitLab = syncMember("gitlab-unconfirmed", "member");
        signInWithGitLab("gitlab-unconfirmed", "member", "unconfirmed@contact.example", null);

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
        seedProvider("github-address-taken", LoginProvider.ProviderType.GITHUB);
        long owner = signIn("github-address-taken", "owner", "taken@contact.example", true);
        long accountId = syncMember("github-address-taken", "member");

        assertThat(signIn("github-address-taken", "member", "TAKEN@contact.example", true))
                .isEqualTo(accountId);

        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isNull();
        assertThat(accountRepository.findById(owner).orElseThrow().getPrimaryEmail())
                .isEqualTo("taken@contact.example");
    }

    @Test
    void shouldGiveTheAddressToOneOfTwoSyncedMembersWhoSignInAtTheSameTime() throws Exception {
        seedProvider("github-address-race", LoginProvider.ProviderType.GITHUB);
        long first = syncMember("github-address-race", "first");
        long second = syncMember("github-address-race", "second");

        signInWhileAnotherIsOpen(
                () -> signIn("github-address-race", "first", "race@contact.example", true),
                () -> signIn("github-address-race", "second", "RACE@contact.example", true));

        assertThat(accountRepository.findAllById(List.of(first, second)))
                .hasSize(2)
                .allSatisfy(account -> assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE))
                .filteredOn(account -> account.getPrimaryEmail() != null)
                .singleElement()
                .satisfies(account -> assertThat(account.getId()).isEqualTo(first));
    }

    @Test
    void shouldSignInTwiceAtTheSameTimeWhileTheAddressBecomesVerified() throws Exception {
        seedProvider("github-sign-in-race", LoginProvider.ProviderType.GITHUB);
        long accountId = signIn("github-sign-in-race", "member", "twice@contact.example", false);

        signInWhileAnotherIsOpen(
                () -> signIn("github-sign-in-race", "member", "twice@contact.example", true),
                () -> signIn("github-sign-in-race", "member", "twice@contact.example", true));

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getPrimaryEmail()).isEqualTo("twice@contact.example");
            assertThat(account.getPrimaryEmailVerifiedAt()).isNotNull();
        });
    }

    @Test
    void shouldClaimASyncedMemberOnceWhenTheFirstSignInArrivesTwiceAtTheSameTime() throws Exception {
        seedProvider("github-claim-race", LoginProvider.ProviderType.GITHUB);
        long accountId = syncMember("github-claim-race", "member");

        signInWhileAnotherIsOpen(
                () -> signIn("github-claim-race", "member", "claimed@contact.example", true),
                () -> signIn("github-claim-race", "member", "claimed@contact.example", true));

        assertThat(accountRepository.findById(accountId).orElseThrow()).satisfies(account -> {
            assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(account.getPrimaryEmail()).isEqualTo("claimed@contact.example");
        });
    }

    /** The second connect must decide on what the first one stored, not on the owner before it. */
    @ParameterizedTest
    @EnumSource(
            value = LoginProvider.ProviderType.class,
            names = {"GITLAB", "OIDC"})
    void shouldTellTheSecondOfTwoConnectsAtTheSameTimeThatTheIdentityIsConnected(LoginProvider.ProviderType type)
            throws Exception {
        String registration = "connect-race";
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
        seedProvider("gitlab-sync-race", LoginProvider.ProviderType.GITLAB);
        // Resolved before the race, because a new provider commits its namespace on its own.
        var row =
                loginProviderRepository.findByRegistrationId("gitlab-sync-race").orElseThrow();
        long provider = providers.resolveServerId(row.getType().name(), row.getBaseUrl());
        var attributes = dated
                ? Map.<String, Object>of("id", "member", "created_at", CREATED)
                : Map.<String, Object>of("id", "member");
        var user = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attributes, "id");

        signInWhileAnotherIsOpen(
                () -> {
                    syncMember("gitlab-sync-race", "member");
                    jdbc.update("UPDATE identity SET linked_at = '2019-01-01T00:00:00Z' WHERE server_id = ?", provider);
                },
                () -> {
                    assertThatThrownBy(() -> service.resolveOrProvision(
                                    "gitlab-sync-race", "member", user, AuthIntentCookie.Intent.login(null, null)))
                            .isInstanceOfSatisfying(
                                    OAuth2AuthenticationException.class,
                                    refusal -> assertThat(refusal.getError().getErrorCode())
                                            .isEqualTo("identity_uncertain"));
                    return 0L;
                });

        assertThat(jdbc.queryForObject(
                        "SELECT a.status FROM account a JOIN identity i ON i.account_id = a.id WHERE i.server_id = ?",
                        String.class,
                        provider))
                .isEqualTo("UNCLAIMED");
    }

    @Test
    void shouldKeepTheRefusalsOfAnUnclaimedAccountWhenItsIdentityIsLinked() {
        seedProvider("github-link-target", LoginProvider.ProviderType.GITHUB);
        seedProvider("github-link-source", LoginProvider.ProviderType.GITHUB);
        long target = signIn("github-link-target", "owner", "owner@contact.example", true);
        long source = syncMember("github-link-source", "member");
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
                "github-link-source",
                "member",
                principal("member", "member@contact.example", true, "member"),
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
        seedProvider("slack-address", LoginProvider.ProviderType.SLACK);
        long accountId = persistedId(
                accountRepository.saveAndFlush(new Account("Member")).getId());
        var slackUser = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", "U1", "team_id", "T1", "email", "slack@contact.example", "email_verified", true),
                "id");

        // The first callback links the identity and the second finds the link.
        for (int callback = 0; callback < 2; callback++) {
            service.resolveOrProvision("slack-address", "U1", slackUser, AuthIntentCookie.Intent.link(accountId, null));
        }

        assertThat(identityRepository.findActiveByAccountId(accountId)).hasSize(1);
        assertThat(accountRepository.findById(accountId).orElseThrow().getPrimaryEmail())
                .isNull();
    }

    @Test
    void deletingAccountCannotAttachANewNativeIdentityOrUpdateAnExistingLink() {
        seedProvider("github-deleting", LoginProvider.ProviderType.GITHUB);
        Account account = service.resolveOrProvision(
                        "github-deleting",
                        "original-native-subject",
                        principal("original-native-subject", "contact@example.test", true, "display"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        long accountId = persistedId(account.getId());
        account.startDeletion(Instant.now());
        accountRepository.saveAndFlush(account);

        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        "github-deleting",
                        "new-native-subject",
                        principal("new-native-subject", "contact@example.test", true, "display"),
                        AuthIntentCookie.Intent.link(accountId, null)))
                .isInstanceOf(OAuth2AuthenticationException.class);
        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        "github-deleting",
                        "original-native-subject",
                        principal("original-native-subject", "contact@example.test", true, "display"),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(identityRepository.findActiveByAccountId(accountId))
                .extracting(Identity::getProviderUserKey)
                .containsExactly("original-native-subject");
    }

    @Test
    void shouldRefuseAReturningLoginWithTheBlockedCodeWhenAnAdminBlockedTheAccount() {
        seedProvider("github-blocked", LoginProvider.ProviderType.GITHUB);
        Account account = service.resolveOrProvision(
                        "github-blocked",
                        "blocked-subject",
                        principal("blocked-subject", "blocked@example.test", true, "blocked"),
                        AuthIntentCookie.Intent.login(null, null))
                .account();
        account.block();
        accountRepository.saveAndFlush(account);

        Assertions.assertThatThrownBy(() -> service.resolveOrProvision(
                        "github-blocked",
                        "blocked-subject",
                        principal("blocked-subject", "blocked@example.test", true, "blocked"),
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
        seedProvider("school-stale", LoginProvider.ProviderType.OIDC);

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "school-stale",
                        "123",
                        principal("123", "stale@example.test", true, "stale"),
                        AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("invalid_issuer"));
        assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM identity i JOIN integration_server s ON s.id = i.server_id
                        WHERE s.server_url = ?
                        """, Long.class, "https://school-stale.example"))
                .isZero();
    }

    @Test
    void shouldRefuseAnIdTokenOfAnotherIssuerOnAnOidcRow() {
        seedProvider("school-other", LoginProvider.ProviderType.OIDC);
        var token = new OidcIdToken(
                "id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("iss", "https://elsewhere.example/realms/school", "sub", "other-issuer"));
        var principal = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), token, "sub");

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "school-other", "other-issuer", principal, AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("invalid_issuer"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key='other-issuer'", Long.class))
                .isZero();
    }

    /** Another server replaces the row under the same registration id after the callback authenticated. */
    @Test
    void shouldRefuseASignInWhoseProviderRowWasReplacedByAnotherTypeAfterItAuthenticated() {
        seedProvider("bound-replaced", LoginProvider.ProviderType.OIDC);
        String authenticated = rowVersion("bound-replaced");
        loginProviderRepository.delete(
                loginProviderRepository.findByRegistrationId("bound-replaced").orElseThrow());
        seedProvider("bound-replaced", LoginProvider.ProviderType.GITLAB);
        OAuth2User principal = principal("4242", "replaced@example.test", true, "replaced");

        assertThatThrownBy(() -> bound("bound-replaced", authenticated, principal, "4242"))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception ->
                                assertThat(exception.getError().getErrorCode()).isEqualTo("provider_changed"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity WHERE provider_user_key='4242'", Long.class))
                .isZero();
    }

    /** An admin edits the row in place after the callback authenticated; a new sign-in then works. */
    @Test
    void shouldRefuseASignInWhoseProviderRowWasEditedAfterItAuthenticatedAndAcceptTheRetry() {
        seedProvider("bound-edited", LoginProvider.ProviderType.OIDC);
        String authenticated = rowVersion("bound-edited");
        LoginProvider row =
                loginProviderRepository.findByRegistrationId("bound-edited").orElseThrow();
        row.setDisplayName("Renamed");
        loginProviderRepository.saveAndFlush(row);
        var token = new OidcIdToken(
                "id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("iss", "https://bound-edited.example", "sub", "edited-subject"));
        OAuth2User principal = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), token, "sub");

        assertThatThrownBy(() -> bound("bound-edited", authenticated, principal, "edited-subject"))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key='edited-subject'", Long.class))
                .isZero();

        bound("bound-edited", rowVersion("bound-edited"), principal, "edited-subject");

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity WHERE provider_user_key='edited-subject'", Long.class))
                .isOne();
    }

    /** The same check covers GitHub and GitLab, whose rows an admin can change during a sign-in too. */
    @Test
    void shouldRefuseAGitHubSignInWhoseProviderRowChangedAfterItAuthenticated() {
        seedProvider("bound-github", LoginProvider.ProviderType.GITHUB);
        String authenticated = rowVersion("bound-github");
        // The client id is a column of the app, which only a managed row writes.
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> loginProviderRepository
                        .findByRegistrationId("bound-github")
                        .orElseThrow()
                        .setClientId("another-client-id"));

        assertThatThrownBy(() -> bound(
                        "bound-github",
                        authenticated,
                        principal("gh-bound", "bound@example.test", true, "bound"),
                        "gh-bound"))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity WHERE provider_user_key='gh-bound'", Long.class))
                .isZero();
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
        long serverId = providers.resolveServerId(row.getType().name(), row.getBaseUrl());
        return people.ensureHuman(new PersonIdentity(serverId, subject, null), "Synced member")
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
        OAuth2User user = principal("member", "member@contact.example", true, "member");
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
                var attempt = executor.submit(OrganizationJobs.captureCall(second));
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
        // The operator sets up Figma, with a fixed address and fixed scopes.
        boolean figma = type == LoginProvider.ProviderType.FIGMA;
        seedProvider(registrationId, type, figma ? "https://www.figma.com" : "https://" + registrationId + ".example");
    }

    private void seedProvider(String registrationId, LoginProvider.ProviderType type, String server) {
        boolean figma = type == LoginProvider.ProviderType.FIGMA;
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setDisplayName(registrationId);
        provider.setBaseUrl(server);
        provider.setSeededFromEnv(figma);
        provider.setServerId(providers.resolveServerId(provider.getType().name(), provider.getBaseUrl()));
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", systemSecrets);
        provider.setScopes(figma ? "current_user:read file_content:read file_versions:read" : "read:user");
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
