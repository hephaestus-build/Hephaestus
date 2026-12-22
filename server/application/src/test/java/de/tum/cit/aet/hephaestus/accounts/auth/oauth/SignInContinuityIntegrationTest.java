package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ProviderAccountCreation;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A sign-in gets the account of a stored identity only if the provider's account is not newer than that identity. */
@ExtendWith(OutputCaptureExtension.class)
class SignInContinuityIntegrationTest extends RealAuthIntegrationTest {
    private static final String SUBJECT = "17";
    private static final Instant STORED = Instant.parse("2026-03-01T10:00:00Z");
    private static final String OLDER = "2024-01-05T08:00:00Z";
    private static final String NEWER = "2026-06-01T08:00:00Z";

    @Autowired
    private AccountProvisioningService service;

    @Autowired
    private HephaestusAuthSuccessHandler handler;

    @Autowired
    private ProviderBinding providerBinding;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountJitCreator creator;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private LoginProviderRepository loginProviders;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** The stored date is 10:00 UTC. The offset decides the last two dates, not the hour that they spell. */
    @ParameterizedTest
    @CsvSource({
        "GITLAB, 2024-01-05T08:00:00Z",
        "GITHUB, 2024-01-05T08:00:00Z",
        "GITLAB, 2026-03-01T10:05:00Z",
        "GITLAB, 2026-03-01T11:30:00.000+02:00",
    })
    void shouldClaimTheSyncedRecordWhenTheProviderAccountIsNotNewer(LoginProvider.ProviderType type, String createdAt) {
        register("git", type);
        long synced = syncMember("git");

        var result = signIn("git", createdAt);

        assertThat(result.account().getId()).isEqualTo(synced);
        assertThat(statusOf(synced)).isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "missing",
            value = {
                "GITLAB, 2026-06-01T08:00:00Z",
                "GITHUB, 2026-06-01T08:00:00Z",
                "GITLAB, 2026-03-01T10:05:01Z",
                "GITLAB, 2026-03-01T09:30:00.000-02:00",
                "GITLAB, missing",
                "GITHUB, missing",
                "GITLAB, yesterday",
            })
    void shouldRefuseTheFirstSignInAndKeepEveryRowWhenTheMatchIsUncertain(
            LoginProvider.ProviderType type, @Nullable String createdAt) {
        register("git", type);
        syncMember("git");

        assertRefusedWithoutAChange(createdAt);
    }

    /** What an identity can look like after its person signed in once. */
    enum Known {
        CLAIMED,
        INSTANCE_ADMIN,
        DISCONNECTED,
        BLOCKED,
    }

    @ParameterizedTest
    @EnumSource(Known.class)
    void shouldRefuseANewerProviderAccountOnAKnownIdentityAndKeepEveryRow(Known known) {
        register("git", LoginProvider.ProviderType.GITLAB);
        knownPerson(known);

        assertRefusedWithoutAChange(NEWER);
    }

    @ParameterizedTest
    @EnumSource(value = Known.class, mode = EnumSource.Mode.EXCLUDE, names = "BLOCKED")
    void shouldSignInAKnownPersonWithTheProviderAccountThatHephaestusStored(Known known) {
        register("git", LoginProvider.ProviderType.GITLAB);
        long account = knownPerson(known);

        assertThat(signIn("git", OLDER).account().getId()).isEqualTo(account);

        assertThat(statusOf(account)).isEqualTo("ACTIVE");
        assertThat(roleOf(account)).isEqualTo(known == Known.INSTANCE_ADMIN ? "APP_ADMIN" : "USER");
        assertThat(identities.findActiveByAccountId(account)).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "missing",
            value = {"missing", "yesterday"})
    void shouldSignInAKnownPersonWithAWarningWhenTheProviderStatesNoDate(
            @Nullable String createdAt, CapturedOutput output) {
        register("git", LoginProvider.ProviderType.GITLAB);
        long account = knownPerson(Known.CLAIMED);

        assertThat(signIn("git", createdAt).account().getId()).isEqualTo(account);

        assertThat(output).contains("auth.claim: not compared");
    }

    private void assertRefusedWithoutAChange(@Nullable String createdAt) {
        var before = rows();
        var response = new MockHttpServletResponse();
        var user = user(createdAt);
        var token = new ProviderBoundToken(user, user.getAuthorities(), "git", rowVersion("git"));

        assertRefused(() -> handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token));

        assertThat(rows()).isEqualTo(before);
        assertThat(response.getCookies())
                .noneSatisfy(cookie -> assertThat(cookie.getMaxAge()).isPositive());
    }

    /** Hephaestus reads no account date of an OpenID Connect provider, whatever claims its ID token has. */
    @Test
    void shouldClaimTheRecordWhenAnOpenIdConnectTokenCarriesADate() {
        register("school", LoginProvider.ProviderType.OIDC);
        long synced = syncMember("school");
        var idToken = new OidcIdToken(
                "id-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("iss", "https://school.example", "sub", SUBJECT, "created_at", NEWER));
        var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken, "sub");

        var result = provision("school", user, AuthIntentCookie.Intent.login(null, null));

        assertThat(result.account().getId()).isEqualTo(synced);
    }

    @Test
    void shouldAbsorbTheSyncedRecordOnlyWhenTheLinkedProviderAccountIsNotNewer() {
        register("git", LoginProvider.ProviderType.GITLAB);
        long synced = syncMember("git");
        long target = accountId(accounts.saveAndFlush(new Account("Signed-in developer")));
        // Another account disconnected the identity earlier. A link replaces that row, a refusal must not.
        long former = accountId(accounts.saveAndFlush(new Account("Former holder")));
        jdbc.update("""
                INSERT INTO identity (account_id, provider_id, provider_user_key, team_key, linked_via, disabled_at)
                VALUES (?, ?, ?, '', 'MANUAL', now())
                """, former, providerId("git"), SUBJECT);
        var before = rows();
        var link = AuthIntentCookie.Intent.link(target, null);

        assertRefused(() -> provision("git", user(NEWER), link));

        assertThat(rows()).isEqualTo(before);

        assertThat(provision("git", user(OLDER), link).identityLinked()).isTrue();
        assertThat(accounts.findById(synced)).isEmpty();
        assertThat(identities.findActiveByAccountId(target))
                .singleElement()
                .satisfies(row -> assertThat(row.getProviderUserKey()).isEqualTo(SUBJECT));
    }

    @Test
    void shouldReconnectADisconnectedIdentityOnlyWhenTheProviderAccountIsNotNewer() {
        register("git", LoginProvider.ProviderType.GITLAB);
        var link = AuthIntentCookie.Intent.link(knownPerson(Known.DISCONNECTED), null);
        var before = rows();

        assertRefused(() -> provision("git", user(NEWER), link));

        assertThat(rows()).isEqualTo(before);
        assertThat(provision("git", user(OLDER), link).identityLinked()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "missing",
            value = {"2026-06-01T08:00:00Z", "missing"})
    void shouldCreateAnAccountForAProviderAccountThatNoRecordNames(@Nullable String createdAt) {
        register("git", LoginProvider.ProviderType.GITLAB);

        var result = signIn("git", createdAt);

        assertThat(statusOf(accountId(result.account()))).isEqualTo("ACTIVE");
        assertThat(identities.findActiveByAccountId(accountId(result.account())))
                .singleElement()
                .satisfies(row -> assertThat(row.getProviderUserKey()).isEqualTo(SUBJECT));
    }

    @Test
    void shouldLinkAnIdentityThatNoRecordNamesWithoutADate() {
        register("git", LoginProvider.ProviderType.GITLAB);
        long target = accountId(accounts.saveAndFlush(new Account("Signed-in developer")));

        assertThat(provision("git", user(null), AuthIntentCookie.Intent.link(target, null))
                        .identityLinked())
                .isTrue();
    }

    static List<ProviderAccountCreation> uncertain() {
        return List.of(new ProviderAccountCreation.At(Instant.parse(NEWER)), new ProviderAccountCreation.Missing());
    }

    /** A member sync can store the person after the sign-in looked for them and before it creates their account. */
    @ParameterizedTest
    @MethodSource("uncertain")
    void shouldRefuseWhenAMemberSyncStoredTheRecordDuringTheSignIn(ProviderAccountCreation creation) {
        register("git", LoginProvider.ProviderType.GITLAB);
        syncMember("git");
        var before = rows();
        var link = new Identity();
        link.setProviderId(providerId("git"));
        link.setProviderUserKey(SUBJECT);

        assertRefused(() -> creator.create(new Account("Newcomer"), link, creation));

        assertThat(rows()).isEqualTo(before);
    }

    @Test
    void shouldGrantTheBootstrapAdminRoleOnlyWhenTheRecordIsClaimed(
            @Autowired VerifiedEmailResolver emails,
            @Autowired ApplicationEventPublisher events,
            @Autowired PersonDataWriteFence fence,
            @Autowired EntityManager entityManager) {
        register("git", LoginProvider.ProviderType.GITLAB);
        long synced = syncMember("git");
        var allowlist = mock(AuthProperties.class);
        when(allowlist.bootstrapAdmins()).thenReturn(List.of("git:" + SUBJECT));
        var bootstrapping = new AccountProvisioningService(
                accounts,
                identities,
                providers,
                loginProviders,
                emails,
                creator,
                new AdminBootstrapPolicy(allowlist),
                Clock.systemUTC(),
                events,
                fence,
                people,
                AuthPropertiesFixture.defaults());
        ReflectionTestUtils.setField(bootstrapping, "entityManager", entityManager);
        var transaction = new TransactionTemplate(transactions);
        var login = AuthIntentCookie.Intent.login(null, null);

        assertRefused(() -> transaction.executeWithoutResult(
                status -> bootstrapping.resolveOrProvision("git", SUBJECT, user(NEWER), login)));

        assertThat(roleOf(synced)).isEqualTo("USER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE app_role = 'APP_ADMIN'", Long.class))
                .isZero();

        transaction.executeWithoutResult(
                status -> bootstrapping.resolveOrProvision("git", SUBJECT, user(OLDER), login));

        assertThat(roleOf(synced)).isEqualTo("APP_ADMIN");
    }

    private static void assertRefused(ThrowingCallable signIn) {
        assertThatThrownBy(signIn)
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        refusal -> assertThat(refusal.getError().getErrorCode()).isEqualTo("identity_uncertain"));
    }

    private AccountProvisioningService.ProvisionResult signIn(String registrationId, @Nullable String createdAt) {
        return provision(registrationId, user(createdAt), AuthIntentCookie.Intent.login(null, null));
    }

    private AccountProvisioningService.ProvisionResult provision(
            String registrationId, OAuth2User user, AuthIntentCookie.Intent intent) {
        var token = new ProviderBoundToken(user, user.getAuthorities(), registrationId, rowVersion(registrationId));
        return providerBinding.provision(
                token, () -> service.resolveOrProvision(registrationId, user.getName(), user, intent));
    }

    /** The fields of {@code GET /user} that GitHub and GitLab both name this way. */
    private static OAuth2User user(@Nullable String createdAt) {
        var attributes = new HashMap<String, Object>(Map.of("id", SUBJECT, "name", "Newcomer"));
        if (createdAt != null) attributes.put("created_at", createdAt);
        return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attributes, "id");
    }

    /** A person whom a member sync stored at {@link #STORED} and who signed in since. */
    private long knownPerson(Known known) {
        long account = syncMember("git");
        signIn("git", OLDER);
        switch (known) {
            case CLAIMED -> {}
            case INSTANCE_ADMIN -> jdbc.update("UPDATE account SET app_role = 'APP_ADMIN' WHERE id = ?", account);
            case DISCONNECTED -> jdbc.update("UPDATE identity SET disabled_at = now() WHERE account_id = ?", account);
            case BLOCKED -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        }
        return account;
    }

    /** A member sync stored the person at {@link #STORED}. */
    private long syncMember(String registrationId) {
        long account = people.ensureHuman(
                        new PersonIdentity(providerId(registrationId), SUBJECT, null), "Synced member")
                .requireAccountId();
        jdbc.update("UPDATE identity SET linked_at = ? WHERE account_id = ?", Timestamp.from(STORED), account);
        return account;
    }

    private void register(String registrationId, LoginProvider.ProviderType type) {
        var provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setDisplayName(registrationId);
        provider.setBaseUrl("https://" + registrationId + ".example");
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", secrets);
        provider.setScopes("read_user");
        loginProviders.saveAndFlush(provider);
    }

    private long providerId(String registrationId) {
        var row = loginProviders.findByRegistrationId(registrationId).orElseThrow();
        return providers.resolveProviderId(row.getType().name(), row.getBaseUrl());
    }

    private String rowVersion(String registrationId) {
        return loginProviders.findByRegistrationId(registrationId).orElseThrow().registrationVersion();
    }

    /** Every row that a sign-in or a link writes, with its content. */
    private List<String> rows() {
        return jdbc.queryForList("""
                SELECT 'account ' || to_jsonb(a) FROM account a
                UNION ALL SELECT 'identity ' || to_jsonb(i) FROM identity i
                UNION ALL SELECT 'session ' || to_jsonb(j) FROM issued_jwt j
                UNION ALL SELECT 'event ' || to_jsonb(e) FROM auth_event e
                ORDER BY 1
                """, String.class);
    }

    private @Nullable String statusOf(long account) {
        return jdbc.queryForObject("SELECT status FROM account WHERE id = ?", String.class, account);
    }

    private @Nullable String roleOf(long account) {
        return jdbc.queryForObject("SELECT app_role FROM account WHERE id = ?", String.class, account);
    }

    private static long accountId(Account account) {
        return Objects.requireNonNull(account.getId());
    }
}
