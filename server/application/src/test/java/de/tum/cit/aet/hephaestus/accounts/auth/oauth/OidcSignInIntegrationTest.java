package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountIdentityQueryService;
import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.IdentityAttributes;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Signs in through an OpenID Connect provider over real HTTP: discovery, the authorization redirect with PKCE and a
 * nonce, the code exchange, the key set and the ID token, against a test issuer on loopback. The guarded transport
 * reaches it through the e2e simulator exemption, which admits that one loopback port and nothing else.
 */
@TestPropertySource(properties = "hephaestus.auth.bootstrap-admins=school:@ada,school:admin-subject")
@Import(OidcSignInIntegrationTest.LoopbackIssuer.class)
class OidcSignInIntegrationTest extends RealAuthIntegrationTest {

    private static final TestIssuer IDP = TestIssuer.start();
    private static final String CLIENT_ID = "hephaestus";
    private static final String CLIENT_SECRET = "test-client-secret";

    @TestConfiguration(proxyBeanMethods = false)
    static class LoopbackIssuer {
        @Bean
        @Primary
        ScmServerEndpointPolicy loopbackIssuerEndpoints(ScmEgressProperties egress) {
            var environment = new MockEnvironment();
            environment.setActiveProfiles("e2e");
            environment.setProperty("hephaestus.e2e.scm-origin", IDP.origin());
            return new ScmServerEndpointPolicy(environment, egress);
        }
    }

    @Autowired
    private WebTestClient web;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private LoginProviderService loginProviders;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    private IdentityAttributes identityAttributes;

    @Autowired
    private GitProviderRegistry providerRegistry;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private LoginProviderRepository loginProviderRows;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** The test issuer's realm of each registration: each provider row needs its own issuer. */
    private final Map<String, String> realms = new HashMap<>();

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @AfterAll
    static void stopIssuer() {
        IDP.server.close();
    }

    @Autowired
    private ConsentService consent;

    @Test
    @UnboundEntryPoint
    void shouldGiveTheFirstWorkspaceOnlyToTheAssignedSubjectOnThisHost() throws Exception {
        var first = fixtureSql.first();
        var admin = fixtureSql.read(ignored -> administrator());
        String token = first.bind().call(() -> {
            var id = Objects.requireNonNull(admin.getId());
            var status = consent.status(id);
            consent.completeFirstLogin(
                    id,
                    new ConsentService.FirstLoginConsentDTO(
                            status.noticeVersion(),
                            true,
                            status.researchOrganization() == null ? null : false,
                            status.researchOrganization()));
            return sessionOf(admin);
        });
        String host = "new-school.example.test";
        String issuer = IDP.issuer("admission");
        var signIn = Map.of(
                "registrationId",
                "school",
                "type",
                "OIDC",
                "baseUrl",
                issuer,
                "clientId",
                CLIENT_ID,
                "clientSecret",
                CLIENT_SECRET);
        web.post()
                .uri("/admin/organizations")
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("host", host, "name", "School", "firstAdminSubject", "previous", "signIn", signIn))
                .exchange()
                .expectStatus()
                .isCreated();
        var owner = RealAuthDatasource.ownerJdbc();
        long target = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM organization WHERE host=?", Long.class, host));
        assertThat(owner.queryForList("SELECT id FROM account WHERE organization_id=?", Long.class, target))
                .isEmpty();
        changeFirstAdmin(token, target, "chosen").expectStatus().isNoContent();
        var browser = web.mutate().defaultHeader(HttpHeaders.HOST, host).build();
        var previous = new LinkedMultiValueMap<String, String>();
        assertThat(signInAt(browser, previous, "school", null, UnaryOperator.identity(), "previous", false, "school")
                        .sessionCookie())
                .isTrue();
        assertThat(owner.queryForList(
                        "SELECT id FROM account WHERE organization_id=? AND organization_admin", Long.class, target))
                .isEmpty();
        var chosen = new LinkedMultiValueMap<String, String>();
        assertThat(signInAt(browser, chosen, "school", null, UnaryOperator.identity(), "chosen", false, "school")
                        .sessionCookie())
                .isTrue();
        long local = Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM account WHERE organization_id=? AND organization_admin AND app_role <> 'APP_ADMIN'",
                Long.class,
                target));
        assertThat(local).isNotEqualTo(admin.getId());
        changeFirstAdmin(token, target, "previous").expectStatus().isEqualTo(409);
        assertThat(owner.queryForList(
                        "SELECT acting_account_id FROM auth_event WHERE event_type='FIRST_ADMIN_ASSIGNED' AND organization_id=?",
                        Long.class,
                        first.id()))
                .containsExactly(admin.getId(), admin.getId());
        assertThat(owner.queryForList(
                        "SELECT account_id FROM auth_event WHERE event_type='ORGANIZATION_ROLE_CHANGED' AND organization_id=?",
                        Long.class,
                        target))
                .containsExactly(local);
        var organization = new OrganizationContext(target, host, false);
        organization.bind().run(() -> {
            var status = consent.status(local);
            consent.completeFirstLogin(
                    local,
                    new ConsentService.FirstLoginConsentDTO(
                            status.noticeVersion(),
                            true,
                            status.researchOrganization() == null ? null : false,
                            status.researchOrganization()));
        });
        browser.post()
                .uri("/workspaces")
                .headers(h -> h.setBearerAuth(Objects.requireNonNull(chosen.getFirst(authProperties.cookieName()))))
                .bodyValue(Map.of("workspaceSlug", "first-team", "displayName", "First team"))
                .exchange()
                .expectStatus()
                .isCreated();
        assertThat(owner.queryForList("SELECT organization_id FROM workspace WHERE slug='first-team'", Long.class))
                .containsExactly(target);
    }

    private WebTestClient.ResponseSpec changeFirstAdmin(String token, long id, String subject) {
        return web.put()
                .uri("/admin/organizations/{id}/first-admin", id)
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("subject", subject))
                .exchange();
    }

    @Test
    void shouldCreateOneAccountKeyedOnTheIssuerAndSubjectAndFindItOnTheNextSignIn() {
        String registration = provider("school");
        String subject = "s-" + UUID.randomUUID();

        SignIn first = signIn(
                registration,
                null,
                claims -> claims.claim("email", subject + "@example.org")
                        .claim("email_verified", true)
                        .claim("tid", "a-tenant"),
                subject);
        SignIn second = signIn(registration, null, UnaryOperator.identity(), subject);

        assertThat(first.location()).doesNotContain("/auth/error");
        assertThat(first.sessionCookie()).isTrue();
        IdentityRow identity = onlyIdentity(registration, subject);
        // The tenant claim does not split the issuer's subject namespace.
        assertThat(identity.providerTeamId()).isEmpty();
        assertThat(accounts.findById(identity.accountId()).orElseThrow().getPrimaryEmailVerifiedAt())
                .isNotNull();
        assertThat(second.location()).doesNotContain("/auth/error");
        assertThat(second.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, subject).accountId()).isEqualTo(identity.accountId());
    }

    /** Asks the store that the callback's own filter writes to, so it fails if the sign-in keeps its tokens there. */
    @Test
    void shouldKeepNoProviderTokensOfAFinishedSignIn() {
        String registration = provider("tokens");
        SignIn finished = signIn(registration, null, UnaryOperator.identity());
        assertThat(finished.sessionCookie()).isTrue();
        var callback = context.getBean("oauthLoginSecurityFilterChain", SecurityFilterChain.class).getFilters().stream()
                .filter(OAuth2LoginAuthenticationFilter.class::isInstance)
                .findFirst()
                .orElseThrow();
        var clients = (OAuth2AuthorizedClientRepository)
                Objects.requireNonNull(ReflectionTestUtils.getField(callback, "authorizedClientRepository"));

        assertThat(clients.<OAuth2AuthorizedClient>loadAuthorizedClient(
                        registration,
                        new TestingAuthenticationToken(finished.subject(), "n/a", "ROLE_USER"),
                        new MockHttpServletRequest()))
                .isNull();
    }

    @Test
    void shouldCreateANewAccountWhenAnExistingAccountHasTheSameVerifiedEmail() {
        String registration = provider("email");
        String email = "shared-" + UUID.randomUUID() + "@example.org";
        String firstSubject = signIn(
                        registration,
                        null,
                        claims -> claims.claim("email", email).claim("email_verified", true))
                .subject();

        String secondSubject = signIn(
                        registration,
                        null,
                        claims -> claims.claim("email", email).claim("email_verified", true))
                .subject();

        assertThat(onlyIdentity(registration, secondSubject).accountId())
                .isNotEqualTo(onlyIdentity(registration, firstSubject).accountId());
    }

    @Test
    void shouldKeepTheSameSubjectAtAnotherIssuerOnTheSameHostApart() {
        String first = provider("realm-a");
        String second = provider("realm-b");
        String subject = "shared-" + UUID.randomUUID();

        signIn(first, null, UnaryOperator.identity(), subject);
        signIn(second, null, UnaryOperator.identity(), subject);

        IdentityRow a = onlyIdentity(first, subject);
        IdentityRow b = onlyIdentity(second, subject);
        assertThat(a.providerId()).isNotEqualTo(b.providerId());
        assertThat(a.accountId()).isNotEqualTo(b.accountId());
    }

    @Test
    void shouldRefuseTheCallbackOfAnotherIssuerBeforeExchangingTheCode() {
        // RFC 9700 § 4.4.2.2: each issuer has its own callback, even when both share a host.
        String started = provider("start");
        String other = provider("other");
        String subject = "s-" + UUID.randomUUID();

        SignIn refused = signIn(started, null, UnaryOperator.identity(), subject, false, other);

        assertThat(IDP.tokenRequests)
                .doesNotContain(Objects.requireNonNull(realms.get(started)), Objects.requireNonNull(realms.get(other)));
        assertThat(refused.location()).contains("/auth/error");
        assertThat(refused.sessionCookie()).isFalse();
        assertThat(identitiesOf(started, subject)).isEmpty();
        assertThat(identitiesOf(other, subject)).isEmpty();
    }

    @Test
    @SuppressWarnings("JavaUtilDate") // Nimbus claim sets take java.util.Date.
    void shouldRefuseATokenThatFailsAnyCheckAndWriteNoAccount() {
        String registration = provider("refusals");
        Map<String, UnaryOperator<JWTClaimsSet.Builder>> refusals = Map.of(
                "another issuer", claims -> claims.issuer(IDP.issuer("elsewhere")),
                "another audience", claims -> claims.audience("someone-else"),
                "another nonce", claims -> claims.claim("nonce", "replayed"),
                "expired",
                        claims -> claims.issueTime(Date.from(Instant.now().minusSeconds(600)))
                                .expirationTime(Date.from(Instant.now().minusSeconds(300))));
        refusals.forEach((reason, change) -> {
            SignIn refused = signIn(registration, null, change);
            assertThat(refused.location()).as(reason).contains("/auth/error");
            assertThat(refused.sessionCookie()).as(reason).isFalse();
            assertThat(identitiesOf(registration, refused.subject())).as(reason).isEmpty();
        });

        SignIn forged =
                signIn(registration, null, UnaryOperator.identity(), "forged-" + UUID.randomUUID(), true, registration);
        assertThat(forged.location()).contains("/auth/error");
        assertThat(forged.sessionCookie()).isFalse();
        assertThat(identitiesOf(registration, forged.subject())).isEmpty();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldGrantBootstrapAdminBySubjectButNotByAnAllowListedUsername(CapturedOutput output) {
        // The allow list names the registration id.
        String registration = provider("school", "school");

        String otherSubject = signIn(registration, null, claims -> claims.claim("preferred_username", "ada"))
                .subject();
        IdentityRow other = onlyIdentity(registration, otherSubject);
        assertThat(output.getAll())
                .contains("auth.bootstrap: new accountId=" + other.accountId())
                .doesNotContain(otherSubject);
        signIn(registration, null, UnaryOperator.identity(), "admin-subject");

        assertThat(roleOf(onlyIdentity(registration, "admin-subject"))).isEqualTo(Account.AppRole.APP_ADMIN);
        assertThat(roleOf(other)).isNotEqualTo(Account.AppRole.APP_ADMIN);
    }

    @Test
    void shouldLinkTheIdentityToTheSignedInAccountAndRefuseItToAnotherClaimedAccount() {
        String registration = provider("link");
        Account owner = accounts.saveAndFlush(new Account("Link owner"));
        String subject = "linked-" + UUID.randomUUID();

        SignIn linked = signIn(registration, owner, UnaryOperator.identity(), subject);
        Account other = accounts.saveAndFlush(new Account("Someone else"));
        SignIn conflict = signIn(registration, other, UnaryOperator.identity(), subject);

        assertThat(linked.location()).doesNotContain("/auth/error");
        IdentityRow identity = onlyIdentity(registration, subject);
        assertThat(identity.accountId()).isEqualTo(owner.getId());
        assertThat(identity.linkedVia()).isEqualTo("MANUAL");
        assertThat(conflict.location()).contains("/auth/error");
        assertThat(onlyIdentity(registration, subject).accountId()).isEqualTo(owner.getId());
    }

    @Test
    void shouldRefuseTheLinkWhenAnotherBrowserRevokesTheSessionBeforeTheCallback() {
        String registration = provider("revoked-link");
        Account owner = accounts.saveAndFlush(new Account("Link owner"));
        String otherBrowser = sessionOf(owner);

        // The issuer has the authorization request. The browser that began the link still holds its old cookie.
        SignIn refused = signIn(registration, owner, claims -> {
            web.delete()
                    .uri("/user/sessions")
                    .headers(headers -> headers.setBearerAuth(otherBrowser))
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
            return claims;
        });

        assertThat(refused.location()).endsWith("/auth/error?code=link_requires_auth");
        assertThat(refused.sessionCookie()).isFalse();
        assertThat(identitiesOf(registration, refused.subject())).isEmpty();
        web.get()
                .uri("/user/sessions")
                .headers(headers -> headers.setBearerAuth(otherBrowser))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].current")
                .isEqualTo(true)
                .jsonPath("$[1]")
                .doesNotExist();

        SignIn retry = signIn(registration, owner, UnaryOperator.identity(), refused.subject());
        assertThat(retry.location()).endsWith("/settings");
        assertThat(retry.sessionCookie()).isFalse();
        assertThat(onlyIdentity(registration, refused.subject()).accountId()).isEqualTo(owner.getId());
    }

    @Test
    void shouldLinkADisconnectedIdentityToAnotherAccountAfterFreshProof() {
        String original = provider("original");
        Account first = accounts.saveAndFlush(new Account("First account"));
        long firstId = Objects.requireNonNull(first.getId());
        SignIn remaining = signIn(original, first, UnaryOperator.identity());
        String registration = providerWithClaim("relink", "uid");
        SignIn linked = signIn(registration, first, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow old = onlyIdentity(registration, linked.subject());
        assertThat(old.accountId()).isEqualTo(firstId);
        assertThat(old.identifier()).isEqualTo("zz00aaa");
        long oldId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM identity WHERE account_id = ? AND provider_id = ?",
                Long.class,
                firstId,
                old.providerId()));
        accountService.unlinkIdentity(firstId, oldId);

        Account second = accounts.saveAndFlush(new Account("Second account"));
        SignIn relinked = signIn(registration, second, claims -> claims.claim("uid", "zz11bbb"), linked.subject());

        assertThat(relinked.location()).doesNotContain("/auth/error");
        IdentityRow current = onlyIdentity(registration, linked.subject());
        assertThat(current.accountId()).isEqualTo(second.getId());
        assertThat(current.linkedVia()).isEqualTo("MANUAL");
        assertThat(current.identifier()).isEqualTo("zz11bbb");
        assertThat(identities.existsById(oldId)).isFalse();
        assertThat(identityAttributes.identifierOf(firstId, registration)).isEmpty();
        assertThat(onlyIdentity(original, remaining.subject()).accountId()).isEqualTo(firstId);
        assertThat(jdbc.queryForList(
                        "SELECT event_type FROM auth_event WHERE account_id = ? AND identity_id IS NULL",
                        String.class,
                        firstId))
                .contains("IDENTITY_UNLINKED");
        assertThat(jdbc.queryForList(
                        "SELECT event_type FROM auth_event WHERE account_id = ? AND result = 'SUCCESS'",
                        String.class,
                        second.getId()))
                .contains("IDENTITY_LINKED");

        personData.eraseForAccount(firstId);
        assertThat(onlyIdentity(registration, linked.subject())).isEqualTo(current);
    }

    @Test
    void shouldSignInWithoutCapturingAnIdentifierWhenNoClaimIsConfigured() {
        String registration = provider("no-claim");
        SignIn login = signIn(
                registration, null, claims -> claims.claim("uid", "zz00aaa").claim("preferred_username", "zz00aaa"));

        assertThat(login.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, login.subject()).identifier()).isNull();
    }

    @Test
    void shouldCaptureAndNormalizeTheConfiguredIdentifierFromTheIdToken() {
        String registration = providerWithClaim("capture", "uid");
        SignIn login = signIn(registration, null, claims -> claims.claim("uid", " ZZ00AAA "));

        assertThat(login.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, login.subject()).identifier()).isEqualTo("zz00aaa");
    }

    @Test
    void shouldCaptureAWholeNumberAsItsDecimalText() {
        String registration = providerWithClaim("number", "personnel_number");
        SignIn login = signIn(registration, null, claims -> claims.claim("personnel_number", 9007199254740993L));

        assertThat(login.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, login.subject()).identifier()).isEqualTo("9007199254740993");
    }

    @Test
    void shouldUpdateTheSameIdentityWhenItsIdentifierChangesAtSignIn() {
        String registration = providerWithClaim("change", "uid");
        SignIn first = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow original = onlyIdentity(registration, first.subject());
        assertThat(original.identifier()).isEqualTo("zz00aaa");

        SignIn second = signIn(registration, null, claims -> claims.claim("uid", "zz00aab"), first.subject());

        assertThat(second.sessionCookie()).isTrue();
        IdentityRow current = onlyIdentity(registration, second.subject());
        assertThat(current.accountId()).isEqualTo(original.accountId());
        assertThat(current.identifier()).isEqualTo("zz00aab");
    }

    @Test
    void shouldClearTheIdentifierWhenTheClaimIsMissingAtTheNextSignIn() {
        String registration = providerWithClaim("missing-claim", "uid");
        SignIn first = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        assertThat(onlyIdentity(registration, first.subject()).identifier()).isEqualTo("zz00aaa");

        SignIn second =
                signIn(registration, null, claims -> claims.claim("preferred_username", "zz00aaa"), first.subject());

        assertThat(second.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, second.subject()).identifier()).isNull();
    }

    @Test
    void shouldClearAnInvalidIdentifierAndStillSignIn() {
        String registration = providerWithClaim("invalid-claim", "uid");
        List<Object> invalidValues = List.of(
                "",
                "z".repeat(65),
                "zz00 aaa",
                "zz00\u00a0aaa",
                "zz00\u0001aaa",
                List.of("zz00aaa"),
                12.5,
                123.0,
                true);
        for (Object invalid : invalidValues) {
            SignIn first = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
            assertThat(onlyIdentity(registration, first.subject()).identifier()).isEqualTo("zz00aaa");

            SignIn second = signIn(registration, null, claims -> claims.claim("uid", invalid), first.subject());

            assertThat(second.sessionCookie()).isTrue();
            assertThat(onlyIdentity(registration, second.subject()).identifier())
                    .isNull();
        }
    }

    @Test
    void shouldCapturePreferredUsernameWhenTheOperatorNamesThatClaim() {
        String registration = providerWithClaim("dex", "preferred_username");
        SignIn login = signIn(
                registration, null, claims -> claims.claim("uid", "zz00aab").claim("preferred_username", " ZZ00AAA "));

        assertThat(login.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, login.subject()).identifier()).isEqualTo("zz00aaa");
    }

    @Test
    void shouldClearTheIdentifierWhenTheIdentityIsDisconnected() {
        String registration = providerWithClaim("disconnect-claim", "uid");
        loginProviders.create(new LoginProviderService.Draft(
                "disconnect-github",
                LoginProvider.ProviderType.GITHUB,
                "GitHub",
                null,
                CLIENT_ID,
                CLIENT_SECRET,
                null,
                null));
        Account owner = accounts.saveAndFlush(new Account("Disconnecting account"));
        long ownerId = Objects.requireNonNull(owner.getId());
        long githubId = providerRegistry.resolveProviderId("GITHUB", "https://github.com");
        jdbc.update(
                "INSERT INTO identity (account_id, provider_id, provider_user_key, linked_via) VALUES (?, ?, ?, ?)",
                ownerId,
                githubId,
                "5678",
                "SIGN_IN");
        SignIn linked = signIn(registration, owner, claims -> claims.claim("uid", "zz00aaa"));
        long oidcIdentityId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM identity WHERE account_id = ? AND provider_id <> ?", Long.class, ownerId, githubId));
        assertThat(onlyIdentity(registration, linked.subject()).identifier()).isEqualTo("zz00aaa");

        accountService.unlinkIdentity(ownerId, oidcIdentityId);

        assertThat(jdbc.queryForObject("SELECT identifier FROM identity WHERE id = ?", String.class, oidcIdentityId))
                .isNull();
    }

    @Test
    void shouldCaptureTheIdentifierOnTheOidcIdentityOnlyWhenTheAccountAlsoHasGitHub() {
        String registration = providerWithClaim("linked-claim", "uid");
        Account owner = accounts.saveAndFlush(new Account("Linked account"));
        long ownerId = Objects.requireNonNull(owner.getId());
        long githubId = providerRegistry.resolveProviderId("GITHUB", "https://github.com");
        jdbc.update(
                "INSERT INTO identity (account_id, provider_id, provider_user_key, linked_via) VALUES (?, ?, ?, ?)",
                ownerId,
                githubId,
                "1234",
                "SIGN_IN");

        SignIn linked = signIn(registration, owner, claims -> claims.claim("uid", "zz00aaa"));

        assertThat(linked.location()).doesNotContain("/auth/error");
        IdentityRow oidc = onlyIdentity(registration, linked.subject());
        assertThat(oidc.accountId()).isEqualTo(ownerId);
        assertThat(oidc.identifier()).isEqualTo("zz00aaa");
        assertThat(jdbc.queryForObject(
                        "SELECT identifier FROM identity WHERE account_id = ? AND provider_id = ?",
                        String.class,
                        ownerId,
                        githubId))
                .isNull();
    }

    @Test
    void shouldReadOnlyTheActiveIdentityOfTheNamedRegistration() {
        String registration = providerWithClaim("active-claim", "uid");
        String otherRegistration = providerWithClaim("other-realm", "uid");
        SignIn login = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow identity = onlyIdentity(registration, login.subject());

        assertThat(identityAttributes.identifierOf(identity.accountId(), registration))
                .contains("zz00aaa");
        assertThat(identityAttributes.identifierOf(identity.accountId(), otherRegistration))
                .isEmpty();
        assertThat(identityAttributes.identifierOf(identity.accountId(), "unknown-provider"))
                .isEmpty();
        jdbc.update(
                "UPDATE identity SET disabled_at = now() WHERE account_id = ? AND provider_id = ?",
                identity.accountId(),
                identity.providerId());
        assertThat(identityAttributes.identifierOf(identity.accountId(), registration))
                .isEmpty();
        assertThat(identityAttributes.holdersOf(registration, "zz00aaa", 2)).isEmpty();
    }

    @Test
    void shouldReturnBothHoldersWithinTheLimitForOneRegistration() {
        String registration = providerWithClaim("holders", "uid");
        String otherRegistration = providerWithClaim("other-holders", "uid");
        long first = holder(registration);
        long second = holder(registration);
        long other = holder(otherRegistration);

        assertThat(identityAttributes.holdersOf(registration, "zz00aaa", 2)).containsExactlyInAnyOrder(first, second);
        assertThat(identityAttributes.holdersOf(registration, "zz00aaa", 1))
                .hasSize(1)
                .allMatch(id -> id == first || id == second);
        assertThat(identityAttributes.holdersOf(otherRegistration, "zz00aaa", 2))
                .containsExactly(other);
    }

    @Test
    void shouldLetTheOperatorSetChangeAndClearTheIdentifierClaim() {
        Account admin = administrator();
        String registration = "admin-claim-" + UUID.randomUUID().toString().substring(0, 8);
        realms.put(registration, registration);

        web.post()
                .uri("/admin/login-providers")
                .headers(headers -> headers.setBearerAuth(sessionOf(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registration,
                        "type",
                        "OIDC",
                        "baseUrl",
                        IDP.issuer(registration),
                        "clientId",
                        CLIENT_ID,
                        "clientSecret",
                        CLIENT_SECRET,
                        "identifierClaim",
                        "uid"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.identifierClaim")
                .isEqualTo("uid");
        assertThat(configuredClaim(registration)).isEqualTo("uid");

        for (String invalid : List.of("uid name", "a".repeat(65), "uid/e", "sub", "email", "aud", "nickname")) {
            patchProvider(admin, registration, Map.of("identifierClaim", invalid))
                    .expectStatus()
                    .isEqualTo(422)
                    .expectBody(Void.class);
            assertThat(configuredClaim(registration)).isEqualTo("uid");
        }
        patchProvider(admin, registration, Map.of("identifierClaim", "Custom.UID:1-2"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.identifierClaim")
                .isEqualTo("Custom.UID:1-2");
        assertThat(configuredClaim(registration)).isEqualTo("Custom.UID:1-2");
        SignIn login = signIn(registration, null, claims -> claims.claim("Custom.UID:1-2", "zz00aaa"));
        long account = onlyIdentity(registration, login.subject()).accountId();
        assertThat(onlyIdentity(registration, login.subject()).identifier()).isEqualTo("zz00aaa");

        patchProvider(admin, registration, Map.of("displayName", "School Login"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(configuredClaim(registration)).isEqualTo("Custom.UID:1-2");
        assertThat(identityAttributes.identifierOf(account, registration))
                .as("an edit that keeps the claim keeps the values")
                .contains("zz00aaa");

        // A value read under the old claim must not answer for the new one before the person signs in again.
        patchProvider(admin, registration, Map.of("identifierClaim", "other_claim"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(identityAttributes.identifierOf(account, registration)).isEmpty();
        assertThat(identityAttributes.holdersOf(registration, "zz00aaa", 2)).isEmpty();
        SignIn again = signIn(registration, null, claims -> claims.claim("other_claim", "zz11bbb"), login.subject());
        assertThat(onlyIdentity(registration, again.subject()).identifier()).isEqualTo("zz11bbb");

        patchProvider(admin, registration, Map.of("identifierClaim", ""))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.identifierClaim")
                .doesNotExist();
        assertThat(configuredClaim(registration)).isNull();
        assertThat(identityAttributes.identifierOf(account, registration)).isEmpty();
        assertThat(identityAttributes.holdersOf(registration, "zz11bbb", 2)).isEmpty();
        SignIn next = signIn(registration, null, claims -> claims.claim("Custom.UID:1-2", "zz00aaa"), login.subject());
        assertThat(next.sessionCookie()).isTrue();
        assertThat(onlyIdentity(registration, next.subject()).identifier()).isNull();
    }

    @Test
    void shouldEraseTheIdentifierWithItsIdentity() {
        String registration = providerWithClaim("erase-claim", "uid");
        SignIn login = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow identity = onlyIdentity(registration, login.subject());
        assertThat(identity.identifier()).isEqualTo("zz00aaa");

        personData.eraseForAccount(identity.accountId());

        assertThat(identitiesOf(registration, login.subject())).isEmpty();
        assertThat(identityAttributes.holdersOf(registration, "zz00aaa", 2)).isEmpty();
    }

    @Test
    void shouldRequireFreshCaptureWhenARegistrationReusesTheIssuerOfADeletedProvider() {
        String oldRegistration = providerWithClaim("old-registration", "uid");
        provider("retained-provider");
        SignIn login = signIn(oldRegistration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow identity = onlyIdentity(oldRegistration, login.subject());
        long accountId = identity.accountId();
        assertThat(identityAttributes.identifierOf(accountId, oldRegistration)).contains("zz00aaa");
        assertThat(identityAttributes.storedIdentifiers(accountId))
                .containsExactly(new IdentityAttributes.StoredIdentifier(oldRegistration, "zz00aaa"));

        String replacement = "replacement-" + UUID.randomUUID().toString().substring(0, 8);
        String realm = Objects.requireNonNull(realms.get(oldRegistration));
        var caller = new TransactionTemplate(transactionManager);
        caller.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var outsideCaller = new TransactionTemplate(transactionManager);
        outsideCaller.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        var providers = mock(GitProviderRegistry.class);
        when(providers.providerTypeName(identity.providerId())).thenReturn("OIDC");
        // The issuer lookup is between discovery of the account's provider IDs and the lookup of its current pairs.
        when(providers.providerServerUrl(identity.providerId())).thenAnswer(invocation -> {
            outsideCaller.executeWithoutResult(status -> {
                loginProviders.delete(oldRegistration);
                loginProviders.create(draft(replacement, realm));
            });
            return IDP.issuer(realm);
        });
        var lookup = new AccountIdentityQueryService(identities, loginProviderRows, providers);
        var stored = caller.execute(status -> lookup.storedIdentifiers(accountId));
        assertThat(stored).isEmpty();

        patchProvider(administrator(), replacement, Map.of("identifierClaim", "uid"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(identityAttributes.identifierOf(accountId, replacement)).isEmpty();
        assertThat(identityAttributes.holdersOf(replacement, "zz00aaa", 2)).isEmpty();

        signIn(replacement, null, claims -> claims.claim("uid", "zz00aab"), login.subject());
        assertThat(identityAttributes.storedIdentifiers(accountId))
                .containsExactly(new IdentityAttributes.StoredIdentifier(replacement, "zz00aab"));
    }

    @Test
    void shouldAnswerNothingForARegistrationReplacedAfterTheCallerReadIt() {
        String oldRegistration = providerWithClaim("raced-registration", "uid");
        provider("retained-provider");
        SignIn first = signIn(oldRegistration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow identity = onlyIdentity(oldRegistration, first.subject());
        String realm = Objects.requireNonNull(realms.get(oldRegistration));
        String replacement = "raced-replacement-" + UUID.randomUUID().toString().substring(0, 8);
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setReadOnly(true);

        // The caller's READ COMMITTED transaction reads the registration, and the replacement commits before the
        // identity read, as in a lookup that joins a placement writer's transaction.
        record Raced(Optional<String> identifier, List<Long> holders) {}
        Raced raced = Objects.requireNonNull(transaction.execute(status -> {
            long oldRow = Objects.requireNonNull(loginProviderRows
                    .findByRegistrationId(oldRegistration)
                    .orElseThrow()
                    .getId());
            CompletableFuture.runAsync(() -> {
                        loginProviders.delete(oldRegistration);
                        loginProviders.create(draft(replacement, realm));
                        realms.put(replacement, realm);
                        patchProvider(administrator(), replacement, Map.of("identifierClaim", "uid"))
                                .expectStatus()
                                .isOk()
                                .expectBody(Void.class);
                        signIn(replacement, null, claims -> claims.claim("uid", "zz99new"), first.subject());
                    })
                    .join();
            return new Raced(
                    identities.findIdentifier(identity.accountId(), identity.providerId(), oldRow),
                    identities.findIdentifierHolders(identity.providerId(), oldRow, "zz99new", 2));
        }));

        assertThat(identityAttributes.identifierOf(identity.accountId(), replacement))
                .contains("zz99new");
        assertThat(raced.identifier()).isEmpty();
        assertThat(raced.holders()).isEmpty();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepTheIdentifierOutOfProviderAndAccountViewsAndLogs(CapturedOutput output) {
        String registration = providerWithClaim("private-claim", "uid");
        SignIn login = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        IdentityRow identity = onlyIdentity(registration, login.subject());
        assertThat(identity.identifier()).isEqualTo("zz00aaa");
        Account owner = accounts.findById(identity.accountId()).orElseThrow();

        web.get()
                .uri("/admin/login-providers")
                .cookie(authProperties.cookieName(), sessionOf(administrator()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .contains(registration, "identifierClaim")
                        .doesNotContain("zz00aaa"));
        web.get()
                .uri("/user/identities")
                .cookie(authProperties.cookieName(), sessionOf(owner))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).contains(login.subject()).doesNotContain("zz00aaa", "\"identifier\""));
        assertThat(output.getAll()).doesNotContain("zz00aaa");
    }

    private long holder(String registration) {
        SignIn login = signIn(registration, null, claims -> claims.claim("uid", "zz00aaa"));
        return onlyIdentity(registration, login.subject()).accountId();
    }

    private Account administrator() {
        var account = new Account("Login provider administrator");
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return accounts.saveAndFlush(account);
    }

    private WebTestClient.ResponseSpec patchProvider(Account admin, String registration, Map<String, String> patch) {
        return web.patch()
                .uri("/admin/login-providers/{registrationId}", registration)
                .headers(headers -> headers.setBearerAuth(sessionOf(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patch)
                .exchange();
    }

    private @Nullable String configuredClaim(String registration) {
        return jdbc.queryForObject(
                "SELECT identifier_claim FROM login_provider WHERE registration_id = ?", String.class, registration);
    }

    private String providerWithClaim(String label, String claim) {
        String registration = provider(label);
        patchProvider(administrator(), registration, Map.of("identifierClaim", claim))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        return registration;
    }

    @Test
    void shouldRefuseAnIssuerWhoseDiscoveryDocumentNamesAnotherIssuer() {
        String registration = "liar-" + UUID.randomUUID().toString().substring(0, 8);
        IDP.liars.add(registration);

        assertThatThrownBy(() -> loginProviders.create(draft(registration, registration)))
                .hasMessageContaining("another issuer");
    }

    @Test
    void shouldRefuseAnIssuerSpellingThatTheDiscoveryDocumentDoesNotName() {
        String registration = "slash-" + UUID.randomUUID().toString().substring(0, 8);
        // Issuers compare as exact strings, so a trailing slash makes another issuer.
        var draft = new LoginProviderService.Draft(
                registration,
                LoginProvider.ProviderType.OIDC,
                "School Login",
                IDP.issuer(registration) + "/",
                CLIENT_ID,
                CLIENT_SECRET,
                null,
                null);

        assertThatThrownBy(() -> loginProviders.create(draft)).hasMessageContaining("another issuer");
    }

    /** Creates an OIDC provider for its own realm of the test issuer through the admin service, which reads discovery. */
    private String provider(String name) {
        return provider(name + "-" + UUID.randomUUID().toString().substring(0, 8), name);
    }

    private String provider(String registration, String name) {
        String realm = name + "-" + UUID.randomUUID().toString().substring(0, 8);
        loginProviders.create(draft(registration, realm));
        realms.put(registration, realm);
        return registration;
    }

    private static LoginProviderService.Draft draft(String registration, String realm) {
        return new LoginProviderService.Draft(
                registration,
                LoginProvider.ProviderType.OIDC,
                "School Login",
                IDP.issuer(realm),
                CLIENT_ID,
                CLIENT_SECRET,
                null,
                null);
    }

    private SignIn signIn(String registration, @Nullable Account linking, UnaryOperator<JWTClaimsSet.Builder> claims) {
        return signIn(registration, linking, claims, "s-" + UUID.randomUUID());
    }

    private SignIn signIn(
            String registration,
            @Nullable Account linking,
            UnaryOperator<JWTClaimsSet.Builder> claims,
            String subject) {
        return signIn(registration, linking, claims, subject, false, registration);
    }

    /** The whole browser round trip: begin, authorization redirect, the issuer's answer, the callback. */
    private SignIn signIn(
            String registration,
            @Nullable Account linking,
            UnaryOperator<JWTClaimsSet.Builder> claims,
            String subject,
            boolean forged,
            String callbackRegistration) {
        return signInAt(
                web, new LinkedMultiValueMap<>(), registration, linking, claims, subject, forged, callbackRegistration);
    }

    @SuppressWarnings("JavaUtilDate") // Nimbus claim sets take java.util.Date.
    private SignIn signInAt(
            WebTestClient browser,
            MultiValueMap<String, String> jar,
            String registration,
            @Nullable Account linking,
            UnaryOperator<JWTClaimsSet.Builder> claims,
            String subject,
            boolean forged,
            String callbackRegistration) {
        // A browser sends its session cookie on every request of the flow, the callback included.
        if (linking != null) jar.add(authProperties.cookieName(), sessionOf(linking));
        String begin =
                "/auth/login?provider=" + registration + (linking == null ? "" : "&mode=link&returnTo=/settings");
        var started = browser.get()
                .uri(begin)
                .cookies(cookies -> cookies.addAll(jar))
                .exchange()
                .expectStatus()
                .is3xxRedirection()
                .expectBody(Void.class)
                .returnResult();
        keep(jar, started);
        var authorize = browser.get()
                .uri(root(location(started)))
                .cookies(cookies -> cookies.addAll(jar))
                .exchange()
                .expectStatus()
                .is3xxRedirection()
                .expectBody(Void.class)
                .returnResult();
        keep(jar, authorize);
        Map<String, String> request = query(location(authorize));
        assertThat(request).containsEntry("code_challenge_method", "S256").containsKeys("nonce", "state");
        String realm = location(authorize).getPath().split("/", -1)[2];
        JWTClaimsSet.Builder token = new JWTClaimsSet.Builder()
                .issuer(IDP.issuer(realm))
                .subject(subject)
                .audience(CLIENT_ID)
                .issueTime(new Date())
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("nonce", request.get("nonce"))
                .claim("name", "Ada Lovelace");
        String code = IDP.code(
                request.get("code_challenge"), IDP.sign(claims.apply(token).build(), forged));
        // The state is base64url and the code a UUID, so neither needs encoding; the server's address helper encodes
        // what it is given once more.
        String callback =
                "/api/login/oauth2/code/" + callbackRegistration + "?code=" + code + "&state=" + request.get("state");
        var answered = browser.get()
                .uri(root(URI.create(callback)))
                .cookies(cookies -> cookies.addAll(jar))
                .exchange()
                .expectStatus()
                .is3xxRedirection()
                .expectBody(Void.class)
                .returnResult();
        keep(jar, answered);
        boolean session = answered.getResponseCookies().keySet().stream()
                .anyMatch(name -> name.endsWith("HEPHAESTUS_AT")
                        && answered.getResponseCookies().getFirst(name) != null
                        && !Objects.requireNonNull(answered.getResponseCookies().getFirst(name))
                                .getValue()
                                .isEmpty());
        return new SignIn(location(answered).toString(), session, subject);
    }

    private record SignIn(String location, boolean sessionCookie, String subject) {}

    private String sessionOf(Account account) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private record IdentityRow(
            long accountId,
            long providerId,
            String providerTeamId,
            String linkedVia,
            @Nullable String identifier) {}

    private IdentityRow onlyIdentity(String registration, String subject) {
        List<IdentityRow> found = identitiesOf(registration, subject);
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private List<IdentityRow> identitiesOf(String registration, String subject) {
        return jdbc.query(
                """
                SELECT i.account_id,i.provider_id,i.provider_team_id,i.linked_via,i.identifier FROM identity i
                JOIN integration_server p ON p.id=i.provider_id
                WHERE p.type='OIDC' AND p.server_url=? AND i.provider_user_key=?
                """,
                (rs, row) -> new IdentityRow(
                        rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                IDP.issuer(Objects.requireNonNull(realms.get(registration))),
                subject);
    }

    private Account.AppRole roleOf(IdentityRow identity) {
        return accounts.findById(identity.accountId()).orElseThrow().getAppRole();
    }

    /** The same path and query on this server. */
    private URI root(URI location) {
        return URI.create(ApiWebTestClient.root(
                context, location.getRawPath() + (location.getRawQuery() == null ? "" : "?" + location.getRawQuery())));
    }

    private static URI location(EntityExchangeResult<?> result) {
        return Objects.requireNonNull(result.getResponseHeaders().getLocation());
    }

    private static void keep(MultiValueMap<String, String> jar, EntityExchangeResult<?> result) {
        for (List<ResponseCookie> cookies : result.getResponseCookies().values()) {
            for (ResponseCookie cookie : cookies) {
                jar.remove(cookie.getName());
                if (!cookie.getMaxAge().isZero()) jar.add(cookie.getName(), cookie.getValue());
            }
        }
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> values = new HashMap<>();
        for (String pair : Objects.requireNonNull(uri.getRawQuery()).split("&", -1)) {
            int separator = pair.indexOf('=');
            values.put(
                    URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
        }
        return values;
    }

    /** A test OpenID provider: discovery, key set and token endpoint for any realm, over real HTTP on loopback. */
    static final class TestIssuer {
        final MockWebServer server = new MockWebServer();
        final RSAKey key = rsa("issuer-key");
        final RSAKey stranger = rsa("stranger-key");
        final Map<String, String[]> codes = new ConcurrentHashMap<>();
        final Set<String> tokenRequests = ConcurrentHashMap.newKeySet();
        final Set<String> liars = ConcurrentHashMap.newKeySet();

        static TestIssuer start() {
            var issuer = new TestIssuer();
            issuer.server.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return issuer.answer(request);
                }
            });
            try {
                issuer.server.start(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return issuer;
        }

        String origin() {
            return "http://127.0.0.1:" + server.getPort();
        }

        String issuer(String realm) {
            return origin() + "/realms/" + realm;
        }

        String code(@Nullable String challenge, String idToken) {
            String code = UUID.randomUUID().toString();
            codes.put(code, new String[] {Objects.requireNonNull(challenge), idToken});
            return code;
        }

        String sign(JWTClaimsSet claims, boolean forged) {
            RSAKey signer = forged ? stranger : key;
            var jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID(key.getKeyID())
                            .type(JOSEObjectType.JWT)
                            .build(),
                    claims);
            try {
                jwt.sign(new RSASSASigner(signer));
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
            return jwt.serialize();
        }

        private MockResponse answer(RecordedRequest request) {
            String path = request.getUrl().encodedPath();
            String[] parts = path.split("/", -1);
            if (parts.length < 3 || !"realms".equals(parts[1])) return json(404, Map.of());
            String realm = parts[2];
            String base = issuer(realm);
            if (path.endsWith("/.well-known/openid-configuration")) {
                return json(
                        200,
                        Map.of(
                                "issuer", liars.contains(realm) ? issuer("someone-else") : base,
                                "authorization_endpoint", base + "/protocol/openid-connect/auth",
                                "token_endpoint", base + "/protocol/openid-connect/token",
                                "jwks_uri", base + "/protocol/openid-connect/certs",
                                "response_types_supported", List.of("code")));
            }
            if (path.endsWith("/protocol/openid-connect/certs")) {
                return json(200, new JWKSet(key.toPublicJWK()).toJSONObject());
            }
            if (path.endsWith("/protocol/openid-connect/token") && "POST".equals(request.getMethod())) {
                tokenRequests.add(realm);
                return token(request);
            }
            return json(404, Map.of());
        }

        private MockResponse token(RecordedRequest request) {
            String expected = "Basic "
                    + Base64.getEncoder()
                            .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
            if (!expected.equals(request.getHeaders().get("Authorization")))
                return json(401, Map.of("error", "invalid_client"));
            var body = request.getBody();
            Map<String, String> form = new HashMap<>();
            for (String pair : (body == null ? "" : body.utf8()).split("&", -1)) {
                int separator = pair.indexOf('=');
                if (separator > 0)
                    form.put(
                            URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8),
                            URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
            }
            String[] pending = codes.remove(form.getOrDefault("code", ""));
            // RFC 7636 § 4.6: the verifier's S256 must be the challenge that the authorization request carried.
            if (pending == null || !pending[0].equals(s256(form.getOrDefault("code_verifier", "")))) {
                return json(400, Map.of("error", "invalid_grant"));
            }
            return json(
                    200,
                    Map.of(
                            "access_token", "opaque-access-token",
                            "token_type", "Bearer",
                            "expires_in", 300,
                            "scope", "openid profile email",
                            "id_token", pending[1]));
        }

        private static String s256(String verifier) {
            try {
                return Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(MessageDigest.getInstance("SHA-256")
                                .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        private static MockResponse json(int status, Map<String, ?> body) {
            return new MockResponse.Builder()
                    .code(status)
                    .addHeader("Content-Type", "application/json")
                    .body(JSONObjectUtils.toJSONString(Map.copyOf(body)))
                    .build();
        }

        private static RSAKey rsa(String id) {
            try {
                return new RSAKeyGenerator(2048).keyID(id).generate();
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
