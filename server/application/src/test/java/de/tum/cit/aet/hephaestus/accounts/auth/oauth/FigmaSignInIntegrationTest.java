package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderClientRegistrationRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Sign-in with the Figma app, of which the instance has one. No other test class uses the app. Each test has its own
 * subjects, person names and browser, and {@link #signInRows} finds by them what a sign-in of the test writes.
 */
class FigmaSignInIntegrationTest extends RealAuthIntegrationTest {
    private static final String EXTENSION_ID = "ijkajblcbajjpjbknfgdiiiljipafiko";
    private static final String EXTENSION_CALLBACK = "https://" + EXTENSION_ID + ".chromiumapp.org/callback";
    private static final String EXTENSION_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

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
    private PeopleRegistryService people;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private HephaestusAuthSuccessHandler handler;

    @Autowired
    private AuthProperties auth;

    @Autowired
    private LoginProviderClientRegistrationRepository registrations;

    private final String test = Unique.name("figma");
    private final String stableId = "stable-" + test;

    private @Nullable RequestAttributes earlierRequest;

    /** The browser of the test. The audit takes it from the request of the thread, also for a sign-in with no account. */
    @BeforeEach
    void useABrowserOfItsOwn() {
        earlierRequest = RequestContextHolder.getRequestAttributes();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request()));
    }

    @AfterEach
    void restoreTheRequest() {
        RequestContextHolder.setRequestAttributes(earlierRequest);
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.addHeader("User-Agent", test);
        return request;
    }

    /** The one app, as an operator configures it: the first test stores it, and no test deletes it. */
    private LoginProvider figma() {
        if (loginProviderRepository.findByRegistrationId("figma").isEmpty())
            seedProvider("figma", LoginProvider.ProviderType.FIGMA);
        var row = loginProviderRepository.findByRegistrationId("figma").orElseThrow();
        row.setEnabled(true);
        row.setBaseUrl("https://www.figma.com");
        row.setScopes("current_user:read file_content:read file_versions:read");
        return loginProviderRepository.saveAndFlush(row);
    }

    private MockHttpServletResponse signIn(LoginProvider row, String subject) throws Exception {
        var principal = new LinkedAccountPrincipal(subject, "Transient handle");
        var token = new ProviderBoundToken(
                principal, principal.getAuthorities(), row.getRegistrationId(), rowVersion(row.getRegistrationId()));
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request(), response, token);
        return response;
    }

    private Map<String, @Nullable Object> signInRows() {
        return new NamedParameterJdbcTemplate(jdbc).queryForMap("""
                        WITH own_identity AS (
                            SELECT * FROM identity WHERE provider_user_key LIKE '%' || :test
                        ), own_account AS (
                            SELECT id FROM account
                             WHERE display_name LIKE '%' || :test OR id IN (SELECT account_id FROM own_identity)
                        )
                        SELECT (SELECT count(*) FROM own_account) AS accounts,
                               (SELECT count(*) FROM own_identity) AS identities,
                               (SELECT count(*) FROM identity_provider
                                 WHERE server_url = 'https://www.figma.com' OR server_url LIKE '%' || :test || '%')
                                   AS providers,
                               (SELECT count(*) FROM auth_event
                                 WHERE user_agent = :test OR account_id IN (SELECT id FROM own_account)) AS events,
                               (SELECT count(*) FROM issued_jwt
                                 WHERE user_agent = :test OR account_id IN (SELECT id FROM own_account)) AS sessions,
                               (SELECT count(*) FROM client_sign_in_handoff
                                 WHERE account_id IN (SELECT id FROM own_account)) AS handoffs,
                               (SELECT count(*) FROM client_session
                                 WHERE account_id IN (SELECT id FROM own_account)) AS clients
                        """, Map.of("test", test));
    }

    @Test
    void shouldRefuseAnUnknownFigmaSubjectWithoutCreatingAnything() throws Exception {
        var row = figma();
        var before = signInRows();
        var response = signIn(row, "unlinked-" + test);
        assertThat(response.getRedirectedUrl()).endsWith("/auth/error?code=no_account");
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(signInRows()).isEqualTo(before);
    }

    @Test
    void shouldSignInTheLinkedAccountOnlyWhileTheInstanceAppIsEnabled() throws Exception {
        var row = figma();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing " + test)).getId());
        var principal = new LinkedAccountPrincipal(stableId, "Old handle");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        row.setEnabled(false);
        row = loginProviderRepository.saveAndFlush(row);
        assertThat(registrations.listRegistrations())
                .extracting(r -> r.getRegistrationId())
                .doesNotContain("figma");
        var before = signInRows();
        assertThat(signIn(row, stableId).getCookie(auth.cookieName())).isNull();
        assertThat(signInRows()).isEqualTo(before);
        row.setEnabled(true);
        row = loginProviderRepository.saveAndFlush(row);
        assertThat(registrations.listRegistrations())
                .extracting(r -> r.getRegistrationId())
                .contains("figma");
        assertThat(signIn(row, stableId).getCookie(auth.cookieName())).isNotNull();
        assertThat(jdbc.queryForList(
                        "SELECT account_id FROM issued_jwt WHERE account_id = ? OR user_agent = ?",
                        Long.class,
                        account,
                        test))
                .containsExactly(account);
        var after = signInRows();
        assertThat(signIn(row, "unlinked-" + test).getRedirectedUrl()).endsWith("/auth/error?code=no_account");
        assertThat(signInRows()).isEqualTo(after);
    }

    @Test
    void shouldRollBackTheIdentityTouchWhenSessionIssuanceFails() throws Exception {
        var row = figma();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing " + test)).getId());
        var principal = new LinkedAccountPrincipal(stableId, "Member");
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
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issued_jwt WHERE account_id = ? OR user_agent = ?",
                        Long.class,
                        account,
                        test))
                .isZero();
    }

    @Test
    void shouldRejectAWorkspaceAppCallbackEvenWithTheSameSubject() throws Exception {
        figma();
        // A real, enabled row of the same type with the pinned scopes. Only the instance app is approved.
        String registration = "workspace-app-" + test;
        seedProvider(registration, LoginProvider.ProviderType.FIGMA);
        var workspaceApp =
                loginProviderRepository.findByRegistrationId(registration).orElseThrow();
        workspaceApp.setScopes("current_user:read file_content:read file_versions:read");
        workspaceApp = loginProviderRepository.saveAndFlush(workspaceApp);
        assertThat(workspaceApp.isEnabled()).isTrue();
        assertThat(registrations.isApproved(workspaceApp)).isFalse();
        var account = persistedId(
                accountRepository.saveAndFlush(new Account("Existing " + test)).getId());
        var principal = new LinkedAccountPrincipal(stableId, "Member");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        var before = signInRows();
        var token =
                new ProviderBoundToken(principal, principal.getAuthorities(), registration, rowVersion(registration));
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request(), response, token);
        assertThat(response.getCookie(auth.cookieName())).isNull();
        assertThat(response.getRedirectedUrl()).endsWith("/auth/error?code=unknown_provider");
        assertThat(signInRows()).isEqualTo(before);
    }

    @Test
    void shouldHandOffAFigmaSignInToTheInstalledClientWithoutASessionCookie(@Autowired AuthIntentCookie intentCookie)
            throws Exception {
        var row = figma();
        var account = persistedId(accountRepository
                .saveAndFlush(new Account("Extension user " + test))
                .getId());
        var principal = new LinkedAccountPrincipal("handoff-" + test, "Old handle");
        service.resolveOrProvision(
                "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(account, null));
        var intent = new MockHttpServletResponse();
        intentCookie.write(
                intent,
                AuthIntentCookie.Intent.client(new AuthIntentCookie.Intent.ClientRequest(
                        EXTENSION_ID, EXTENSION_CALLBACK, EXTENSION_CHALLENGE, "state-1")));
        var request = request();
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
            @Autowired PersonDataWriteFence fence,
            @Autowired ApplicationEventPublisher events,
            @Autowired VerifiedEmailResolver emails)
            throws Exception {
        figma();
        var enabled = creatingFigmaAccounts(creator, fence, events, emails, List.of());
        var subject = "racing-" + UUID.randomUUID();
        var version = rowVersion("figma");
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var attempts = List.of(
                    executor.submit(() -> firstFigmaSignIn(enabled, subject, version, start)),
                    executor.submit(() -> firstFigmaSignIn(enabled, subject, version, start)));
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
            PersonDataWriteFence fence,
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
                fence,
                people,
                AuthPropertiesFixture.withLoginProviders(Map.of("figma", seed)));
    }

    @Test
    void shouldCreateOnlyWithPermissionAndBootstrapBySubjectAlone(
            @Autowired AccountJitCreator creator,
            @Autowired PersonDataWriteFence fence,
            @Autowired ApplicationEventPublisher events,
            @Autowired VerifiedEmailResolver emails) {
        figma();
        String adminId = "admin-" + test;
        var enabled =
                creatingFigmaAccounts(creator, fence, events, emails, List.of("figma:@Transient", "figma:" + adminId));
        for (String id : List.of("regular-" + test, adminId)) {
            var principal = new LinkedAccountPrincipal(id, "Transient");
            var token = new ProviderBoundToken(principal, principal.getAuthorities(), "figma", rowVersion("figma"));
            var account = providerBinding
                    .provision(token, () -> enabled.resolveOrProvision("figma", id, principal, null))
                    .account();
            assertThat(account.getAppRole())
                    .isEqualTo(id.equals(adminId) ? Account.AppRole.APP_ADMIN : Account.AppRole.USER);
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
        figma();
        String subject = "linked-" + test;
        long target = persistedId(accountRepository
                .saveAndFlush(new Account("Existing member " + test))
                .getId());
        var principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of(
                        "id",
                        subject,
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
            assertThat(row.getProviderUserKey()).isEqualTo(subject);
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
        var second = new DefaultOAuth2User(principal.getAuthorities(), Map.of("id", "second-" + test), "id");
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "figma", second.getName(), second, AuthIntentCookie.Intent.link(target, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("provider_already_linked"));
        assertThat(identityRepository.findByAccount_Id(target))
                .extracting(Identity::getProviderUserKey)
                .containsExactly(subject);
        long other = persistedId(accountRepository
                .saveAndFlush(new Account("Another member " + test))
                .getId());
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "figma", principal.getName(), principal, AuthIntentCookie.Intent.link(other, null)))
                .isInstanceOf(AccountLinkConflictException.class);
        assertThat(identityRepository.findByAccount_Id(other)).isEmpty();
    }

    private String rowVersion(String registrationId) {
        return loginProviderRepository
                .findByRegistrationId(registrationId)
                .orElseThrow()
                .registrationVersion();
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

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
