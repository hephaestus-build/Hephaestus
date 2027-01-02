package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePasskeyPolicyController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredAccounts;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

// The same declaration as McpPasskeyConsentIntegrationTest, so both share one context.
@TestPropertySource(
        properties = {"hephaestus.auth.dev-login-enabled=true", "hephaestus.auth.passkeys.instance-admin-required=true"
        })
class PasskeyLifecycleIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtDecoder decoder;

    @Autowired
    private AuthSessionService sessions;

    @Autowired
    private IssuedJwtRepository tokens;

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private PasskeyChallengeRepository challenges;

    @Autowired
    private PasskeyRecoveryCodeRepository recoveryCodes;

    @Autowired
    private PasskeyCredentialRepository credentials;

    @Autowired
    private RestoredAccounts restored;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookie;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @BeforeEach
    void requireAuditAccountConstraint() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid = 'public.auth_event'::regclass AND confrelid = 'public.account'::regclass
                  AND conname = 'sfk_auth_event_account_id' AND confdeltype = 'n'
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void shouldEndThePendingRefreshSuccessorWhenStepUpIsFollowedByLogout() throws GeneralSecurityException {
        assertStepUpEndsPendingSuccessor(false);
    }

    @Test
    void shouldEndThePendingRefreshSuccessorWhenTheSteppedUpSessionIsRevoked() throws GeneralSecurityException {
        assertStepUpEndsPendingSuccessor(true);
    }

    private void assertStepUpEndsPendingSuccessor(boolean revoke) throws GeneralSecurityException {
        Account account = account();
        Long accountId = Objects.requireNonNull(account.getId());
        String held = token(account, null);
        String csrf = csrf();
        var authenticator = new PasskeyTestAuthenticator();
        enroll(held, csrf, authenticator, "Laptop");
        var refresh = post("/auth/refresh", held, csrf)
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class);
        String unused = Objects.requireNonNull(refresh.getResponseCookies().getFirst(cookie))
                .getValue();

        String steppedUp = verify(held, csrf, account, authenticator, 1);
        UUID current =
                UUID.fromString(Objects.requireNonNull(decoder.decode(steppedUp).getId()));
        assertThat(sessions.activeSessions(accountId))
                .extracting(AuthSessionService.SessionEntry::jti)
                .containsExactly(current);
        if (revoke) {
            sessions.revokeSession(accountId, current);
        } else {
            sessions.logout(accountId, current, null, new MockHttpServletResponse());
        }

        client.get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookie + "=" + unused)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(tokens.findActiveByAccountId(accountId, Instant.now())).isEmpty();
    }

    private long auditCount(Account account, String type, String result, @Nullable String reason) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM auth_event
                WHERE account_id = ? AND event_type = ? AND result = ?
                  AND failure_reason IS NOT DISTINCT FROM ?
                """, Long.class, account.getId(), type, result, reason));
    }

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    private record WorkspaceActor(Account account, Workspace workspace) {}

    // Workspace access is account-owned; no provider identity is needed to hold a role.
    private WorkspaceActor workspaceActor(WorkspaceRole role) {
        String slug = "passkey-" + role.name().toLowerCase(Locale.ROOT) + "-"
                + UUID.randomUUID().toString().substring(0, 8);
        var account = accounts.saveAndFlush(new Account(slug));
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAdminPasskeyRequired(true);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, workspace);
        var membership = new Membership();
        membership.setId(new Membership.Id(workspace.getId(), account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(role);
        memberships.saveAndFlush(membership);
        return new WorkspaceActor(account, workspace);
    }

    private boolean boardReviewsEnabled(Workspace workspace) {
        return Boolean.TRUE.equals(workspaces
                .findById(workspace.getId())
                .orElseThrow()
                .getFeatures()
                .getBoardReviewsEnabled());
    }

    private WebTestClient.RequestBodySpec patch(String path, String token, String csrf) {
        return client.patch()
                .uri(path)
                .header(HttpHeaders.COOKIE, cookie + "=" + token + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
    }

    @Test
    void shouldRequirePasskeysForWorkspaceAdministrationButNotMemberAccess() {
        var admin = workspaceActor(WorkspaceRole.ADMIN);
        String base = "/workspaces/" + admin.workspace().getWorkspaceSlug();
        String csrf = csrf();
        String oauth = token(admin.account(), null);
        client.get()
                .uri(base + "/members/me")
                .header(HttpHeaders.COOKIE, cookie + "=" + oauth)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.role")
                .isEqualTo("ADMIN");
        patch(base + "/features", oauth, csrf)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, null, null, true))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        assertThat(boardReviewsEnabled(admin.workspace())).isFalse();
        patch(base + "/features", token(admin.account(), Instant.now()), csrf)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, null, null, true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSlug")
                .isEqualTo(admin.workspace().getWorkspaceSlug());
        assertThat(boardReviewsEnabled(admin.workspace())).isTrue();
        var member = workspaceActor(WorkspaceRole.MEMBER);
        String memberBase = "/workspaces/" + member.workspace().getWorkspaceSlug();
        client.get()
                .uri(memberBase + "/members/me")
                .header(HttpHeaders.COOKIE, cookie + "=" + token(member.account(), null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.role")
                .isEqualTo("MEMBER");
        patch(memberBase + "/features", token(member.account(), Instant.now()), csrf)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, null, null, true))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(boardReviewsEnabled(member.workspace())).isFalse();
    }

    @Test
    void shouldRequireFreshOwnerProofForBothWorkspacePolicyDirections() {
        var owner = workspaceActor(WorkspaceRole.OWNER);
        String path = "/workspaces/" + owner.workspace().getWorkspaceSlug() + "/passkey-policy";
        String csrf = csrf();
        patch(path, token(owner.account(), null), csrf)
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(false))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        patch(path, token(owner.account(), Instant.now()), csrf)
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.required")
                .isEqualTo(false);
        patch(path, token(owner.account(), null), csrf)
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(true))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        patch(path, token(owner.account(), Instant.now()), csrf)
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.required")
                .isEqualTo(true);
        var admin = workspaceActor(WorkspaceRole.ADMIN);
        patch(
                        "/workspaces/" + admin.workspace().getWorkspaceSlug() + "/passkey-policy",
                        token(admin.account(), Instant.now()),
                        csrf)
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(false))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldRequireInstanceElevationProofWithoutGrantingWorkspaceOwnership() {
        var member = workspaceActor(WorkspaceRole.MEMBER);
        var admin = account();
        var workspace = member.workspace();
        post(
                        "/admin/organizations/" + workspace.getOrganizationId() + "/emergency-access/"
                                + workspace.getId(),
                        token(admin, Instant.now()),
                        csrf())
                .bodyValue(Map.of("reason", "Check workspace access"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        String base = "/workspaces/~" + workspace.getId();
        client.get()
                .uri(base + "/members")
                .header(HttpHeaders.COOKIE, cookie + "=" + token(admin, null))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        client.get()
                .uri(base + "/members")
                .header(HttpHeaders.COOKIE, cookie + "=" + token(admin, Instant.now()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        patch(base + "/passkey-policy", token(admin, Instant.now()), csrf())
                .bodyValue(new WorkspacePasskeyPolicyController.UpdateWorkspacePasskeyPolicyDTO(false))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    private Account account() {
        var account = new Account("Passkey administrator");
        account.setAppRole(Account.AppRole.APP_ADMIN);
        account.setOrganizationAdmin(true);
        return accounts.save(account);
    }

    private String token(Account account, @Nullable Instant proof) {
        return issuer.issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.browserSession(
                                Instant.now().plus(Duration.ofHours(1)), Instant.now(), proof, "credential-of-proof"),
                        null)
                .value();
    }

    private String csrf() {
        var result = client.get()
                .uri("/identity-providers")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        return Objects.requireNonNull(result.getResponseCookies().getFirst("__Host-XSRF-TOKEN"))
                .getValue();
    }

    private WebTestClient.RequestBodySpec post(String path, String token, String csrf) {
        return client.post()
                .uri(path)
                .header(HttpHeaders.COOKIE, cookie + "=" + token + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
    }

    @Autowired
    private LoginProviderRepository providers;

    @Autowired
    private GitProviderRegistry namespaces;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private AuthProperties auth;

    private record Registered(Account account, Identity link, PasskeyTestAuthenticator key, String previous) {
        String handle() {
            return Objects.requireNonNull(account.getPasskeyUserHandle());
        }
    }

    private Registered registered(Account account, String csrf) throws GeneralSecurityException {
        var provider = new LoginProvider();
        provider.setRegistrationId("passkey-test");
        provider.setType(LoginProvider.ProviderType.GITHUB);
        provider.setDisplayName("GitHub");
        provider.setBaseUrl("https://passkey.example");
        provider.setServerId(namespaces.resolveServerId(provider.getType().name(), provider.getBaseUrl()));
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", secrets);
        provider.setScopes("read:user");
        providers.saveAndFlush(provider);
        var link = new Identity();
        link.setAccount(account);
        link.setServerId(namespaces.resolveServerId("GITHUB", provider.getBaseUrl()));
        link.setProviderUserKey("passkey-owner");
        identities.saveAndFlush(link);
        var key = new PasskeyTestAuthenticator();
        String previous = token(account, null);
        enroll(previous, csrf, key, "Laptop");
        return new Registered(
                accounts.findById(Objects.requireNonNull(account.getId())).orElseThrow(), link, key, previous);
    }

    private record Challenge(PasskeyService.PasskeyOptionsDTO options, String binding) {
        PasskeyController.VerifyPasskeyRequestDTO assertion(
                PasskeyTestAuthenticator key, String handle, boolean verified) throws GeneralSecurityException {
            return new PasskeyController.VerifyPasskeyRequestDTO(
                    options.challengeId(),
                    key.assertCredential(options.optionsJson(), handle, verified, "https://hephaestus.build", 0));
        }
    }

    private Challenge begin(String csrf) {
        return begin(csrf, null);
    }

    private Challenge begin(String csrf, @Nullable String existing) {
        var request = client.post().uri("/auth/passkey/options");
        if (existing != null) request.cookie("__Host-PASSKEY_SIGN_IN", existing);
        var result = request.cookie("__Host-XSRF-TOKEN", csrf)
                .header("X-XSRF-TOKEN", csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult();
        var binding = Objects.requireNonNull(result.getResponseCookies().getFirst("__Host-PASSKEY_SIGN_IN"));
        assertThat(binding.isHttpOnly()).isTrue();
        assertThat(binding.isSecure()).isTrue();
        assertThat(binding.getMaxAge()).isEqualTo(Duration.ofMinutes(5));
        return new Challenge(Objects.requireNonNull(result.getResponseBody()), binding.getValue());
    }

    private WebTestClient.RequestBodySpec finish(String csrf, String binding, String returnTo) {
        return client.post()
                .uri("/auth/passkey?returnTo={returnTo}", returnTo)
                .cookie("__Host-XSRF-TOKEN", csrf)
                .cookie("__Host-PASSKEY_SIGN_IN", binding)
                .header("X-XSRF-TOKEN", csrf);
    }

    private void refused(String csrf, String binding, PasskeyController.VerifyPasskeyRequestDTO assertion) {
        finish(csrf, binding, "/")
                .bodyValue(assertion)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectCookie()
                .doesNotExist(cookie)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Couldn’t sign in with a passkey. Try again or use a linked account.");
    }

    @Test
    void shouldSignInAndVerifyWithOneConnection() throws GeneralSecurityException, SQLException {
        var pool = dataSource.unwrap(HikariDataSource.class);
        var owner = registered(account(), csrf());
        String csrf = csrf();
        var challenge = begin(csrf);
        int previous = pool.getMaximumPoolSize();
        try {
            pool.setMaximumPoolSize(1);
            pool.getHikariPoolMXBean().softEvictConnections();
            var result = finish(csrf, challenge.binding(), "/")
                    .bodyValue(challenge.assertion(owner.key(), owner.handle(), true))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .returnResult(Void.class);
            String token = Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                    .getValue();
            verify(token, csrf(), owner.account(), owner.key(), 1);
        } finally {
            pool.setMaximumPoolSize(previous);
        }
    }

    @Test
    void shouldConsumeEachTabsChallengeIndependently() throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        var first = begin(csrf);
        var second = begin(csrf, first.binding());
        assertThat(second.binding()).isEqualTo(first.binding());
        for (var tab : new Challenge[] {first, second}) {
            String currentCsrf = csrf();
            var assertion = tab.assertion(owner.key(), owner.handle(), true);
            finish(currentCsrf, second.binding(), "/")
                    .bodyValue(assertion)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectCookie()
                    .doesNotExist("__Host-PASSKEY_SIGN_IN");
            refused(currentCsrf, second.binding(), assertion);
        }
    }

    @Test
    void shouldStartANewSessionOnceAndStillRequireConfirmationForAdminAccess() throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        var challenge = begin(csrf);
        var options = new PasskeyJson().readRequest(challenge.options().optionsJson());
        assertThat(options.getAllowCredentials()).isEmpty();
        var assertion = challenge.assertion(owner.key(), owner.handle(), true);
        client.post()
                .uri("/auth/passkey")
                .cookie("__Host-XSRF-TOKEN", csrf)
                .header("X-XSRF-TOKEN", csrf)
                .bodyValue(assertion)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectCookie()
                .doesNotExist(cookie);
        refused(csrf, begin(csrf).binding(), assertion);

        var result = finish(csrf, challenge.binding(), "//other.example")
                .cookie(cookie, owner.previous())
                .bodyValue(assertion)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.returnTo")
                .isEqualTo("/")
                .returnResult();
        String signedIn = Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                .getValue();
        var jwt = decoder.decode(signedIn);
        assertThat(jwt.getSubject()).isEqualTo(String.valueOf(owner.account().getId()));
        UUID current = UUID.fromString(Objects.requireNonNull(jwt.getId()));
        UUID previous = UUID.fromString(
                Objects.requireNonNull(decoder.decode(owner.previous()).getId()));
        assertThat(current).isNotEqualTo(previous);
        assertThat(tokens.findById(current).orElseThrow().getBrowserSessionId()).isEqualTo(current);
        assertThat(jwt.<Long>getClaim("session_exp"))
                .isEqualTo(Objects.requireNonNull(jwt.<Long>getClaim("auth_time"))
                        + auth.sessionMaxLifetime().toSeconds());
        assertThat(jwt.hasClaim("passkey_time")).isFalse();
        assertThat(jwt.hasClaim("passkey_credential")).isFalse();
        assertThat(auditCount(owner.account(), "LOGIN", "SUCCESS", null)).isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT details::jsonb ->> 'method' FROM auth_event WHERE event_type = 'LOGIN' AND account_id = ?",
                        String.class,
                        owner.account().getId()))
                .isEqualTo("passkey");
        refused(csrf, challenge.binding(), assertion);
        client.get()
                .uri("/admin/users")
                .cookie(cookie, signedIn)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        String confirmed = verify(signedIn, csrf(), owner.account(), owner.key(), 1);
        client.get()
                .uri("/admin/users")
                .cookie(cookie, confirmed)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** A passkey that its owner removed after the backup is in the restored database again. */
    @Test
    void shouldRefuseEachPasskeyOfTheBackupAfterARestore() throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        long accountId = Objects.requireNonNull(owner.account().getId());
        recoveryCodes.save(new PasskeyRecoveryCode(PasskeyService.hash("code-of-the-backup"), owner.account()));
        var started = begin(csrf);
        var blocked = account();
        String blockedToken = token(blocked, null);
        enroll(blockedToken, csrf, new PasskeyTestAuthenticator(), "Blocked");
        challenges.save(new PasskeyChallenge(
                blocked,
                UUID.fromString(
                        Objects.requireNonNull(decoder.decode(blockedToken).getId())),
                "REGISTER",
                "{}",
                Instant.now().plusSeconds(60)));
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked.getId());

        restored.signEveryoneOut();

        for (String table : List.of("passkey_challenge", "passkey_recovery_code", "passkey_credential"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class))
                    .as(table)
                    .isZero();
        refused(csrf, started.binding(), started.assertion(owner.key(), owner.handle(), true));
        var fresh = begin(csrf);
        refused(csrf, fresh.binding(), fresh.assertion(owner.key(), owner.handle(), true));
        String signedIn = token(accounts.findById(accountId).orElseThrow(), null);
        post("/user/passkeys/recovery", signedIn, csrf)
                .bodyValue(new PasskeyController.RecoverPasskeyRequestDTO("code-of-the-backup"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertAdminAccess(signedIn, false);

        // The owner signed in through the provider and adds a passkey, which opens the protected access again.
        var replacement = new PasskeyTestAuthenticator();
        enroll(signedIn, csrf, replacement, "Added after the restore");
        var account = accounts.findById(accountId).orElseThrow();
        assertAdminAccess(verify(signedIn, csrf, account, replacement, 1), true);
    }

    private void assertAdminAccess(String token, boolean open) {
        client.get()
                .uri("/admin/users")
                .cookie(cookie, token)
                .exchange()
                .expectStatus()
                .isEqualTo(open ? 200 : 403)
                .expectBody(Void.class);
    }

    @Test
    void shouldSignInAnOrdinaryAccountWithoutGrantingWorkspaceMembership() throws GeneralSecurityException {
        String csrf = csrf();
        var member = workspaceActor(WorkspaceRole.MEMBER);
        var owner = registered(member.account(), csrf);
        var membership =
                new Membership.Id(member.workspace().getId(), member.account().getId());
        memberships.deleteById(membership);
        var challenge = begin(csrf);
        var result = finish(csrf, challenge.binding(), "/w/former")
                .bodyValue(challenge.assertion(owner.key(), owner.handle(), true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.returnTo")
                .isEqualTo("/w/former")
                .returnResult();
        String signedIn = Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                .getValue();
        client.get()
                .uri("/user")
                .cookie(cookie, signedIn)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/{slug}/members/me", member.workspace().getWorkspaceSlug())
                .cookie(cookie, signedIn)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"BLOCKED", "DELETING", "DELETED"})
    void shouldRefuseAnInactiveAccountEvenWithAValidAssertion(Account.Status status) throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        var challenge = begin(csrf);
        var assertion = challenge.assertion(owner.key(), owner.handle(), true);
        var account = owner.account();
        if (status == Account.Status.BLOCKED) {
            account.block();
        } else {
            account.startDeletion(Instant.now());
            account = accounts.saveAndFlush(account);
            if (status == Account.Status.DELETED) account.markDeleted();
        }
        accounts.saveAndFlush(account);
        refused(csrf, challenge.binding(), assertion);
        assertThat(auditCount(account, "LOGIN", "SUCCESS", null)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "unknown", "unverified", "wrong-handle", "disconnected", "disabled"})
    void shouldRefuseAndConsumeAnInvalidSignIn(String cause) throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        var challenge = begin(csrf);
        var assertion = challenge.assertion(
                cause.equals("unknown") ? new PasskeyTestAuthenticator() : owner.key(),
                cause.equals("wrong-handle") ? "AAAA" : owner.handle(),
                !cause.equals("unverified"));
        if (cause.equals("expired")) {
            jdbc.update(
                    "UPDATE passkey_challenge SET expires_at = now() WHERE id = ?",
                    challenge.options().challengeId());
        } else if (cause.equals("disconnected")) {
            owner.link().setDisabledAt(Instant.now());
            identities.saveAndFlush(owner.link());
        } else if (cause.equals("disabled")) {
            var provider = providers.findByRegistrationId("passkey-test").orElseThrow();
            provider.setEnabled(false);
            providers.saveAndFlush(provider);
        }
        refused(csrf, challenge.binding(), assertion);
        if (!cause.equals("expired"))
            assertThat(challenges.existsById(challenge.options().challengeId())).isFalse();
        assertThat(auditCount(owner.account(), "LOGIN", "SUCCESS", null)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/passkey/options", "/auth/passkey"})
    void shouldRequireCsrfEvenWithAnAuthorizationHeader(String path) {
        client.post()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer ignored")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldReplaceAMalformedBindingAndRefuseItForSignIn() throws GeneralSecurityException {
        String csrf = csrf();
        var owner = registered(account(), csrf);
        var challenge = begin(csrf, "malformed");
        assertThat(UUID.fromString(challenge.binding())).isNotNull();
        var assertion = challenge.assertion(owner.key(), owner.handle(), true);
        refused(csrf, "malformed", assertion);
        finish(csrf, challenge.binding(), "/")
                .bodyValue(assertion)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldRejectInvalidInputBeforeSignIn() {
        String csrf = csrf();
        client.post()
                .uri("/auth/passkey")
                .cookie("__Host-XSRF-TOKEN", csrf)
                .header("X-XSRF-TOKEN", csrf)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        for (String credential : new String[] {"", "x".repeat(65537), "null", "{}"}) {
            var challenge = begin(csrf);
            refused(
                    csrf,
                    challenge.binding(),
                    new PasskeyController.VerifyPasskeyRequestDTO(
                            challenge.options().challengeId(), credential));
            if (credential.length() > 65536) {
                assertThat(challenges.existsById(challenge.options().challengeId()))
                        .isTrue();
            }
        }
    }

    @Test
    void shouldDenyOAuthOnlyInstanceAdminWhileKeepingEnrollmentAvailable() {
        String token = token(account(), null);
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + token)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        post("/user/passkeys/registration-options", token, csrf())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.optionsJson")
                .isNotEmpty();
    }

    @Test
    void shouldAcceptVerifiedSessionForInstanceAdminRead() {
        String token = token(account(), Instant.now());
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldConsumeEnrollmentChallengeEvenWhenCredentialIsInvalid() {
        var account = account();
        String token = token(account, null);
        String csrf = csrf();
        var options = post("/user/passkeys/registration-options", token, csrf())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult()
                .getResponseBody();
        Objects.requireNonNull(options);
        post("/user/passkeys", token, csrf)
                .bodyValue(
                        new PasskeyController.RegisterPasskeyRequestDTO(options.challengeId(), "{}", "Invalid device"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(challenges.findById(options.challengeId())).isEmpty();
        post("/user/passkeys", token, csrf)
                .bodyValue(new PasskeyController.RegisterPasskeyRequestDTO(options.challengeId(), "{}", "Replay"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldBindEnrollmentChallengeToAccountAndSession() {
        var account = account();
        String token = token(account, null);
        String csrf = csrf();
        var options = post("/user/passkeys/registration-options", token, csrf())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult()
                .getResponseBody();
        Objects.requireNonNull(options);
        post("/user/passkeys", token(account, null), csrf)
                .bodyValue(
                        new PasskeyController.RegisterPasskeyRequestDTO(options.challengeId(), "{}", "Wrong session"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(challenges.findById(options.challengeId())).isPresent();
        post("/user/passkeys", token(account(), null), csrf)
                .bodyValue(
                        new PasskeyController.RegisterPasskeyRequestDTO(options.challengeId(), "{}", "Wrong account"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(challenges.findById(options.challengeId())).isPresent();
    }

    @Test
    void shouldRestrictRecoveryAndConsumeCodesOnce() throws GeneralSecurityException {
        var account = account();
        String initiating = token(account, null);
        String csrf = csrf();
        var original = new PasskeyTestAuthenticator();
        enroll(initiating, csrf, original, "Original");
        String otherSession = token(account, Instant.now());
        assertThat(credentials.findByAccountId(Objects.requireNonNull(account.getId())))
                .hasSize(1);
        recoveryCodes.save(new PasskeyRecoveryCode(PasskeyService.hash("test-code"), account));
        var result = post("/user/passkeys/recovery", initiating, csrf)
                .bodyValue(new PasskeyController.RecoverPasskeyRequestDTO("test-code"))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        String recovered = Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                .getValue();
        assertThat(accounts.findById(Objects.requireNonNull(account.getId()))
                        .orElseThrow()
                        .isPasskeyRecoveryRequired())
                .isTrue();
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + recovered)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        post("/user/passkeys/recovery", recovered, csrf)
                .bodyValue(new PasskeyController.RecoverPasskeyRequestDTO("test-code"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(credentials.findByAccountId(Objects.requireNonNull(account.getId())))
                .isEmpty();
        client.get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookie + "=" + otherSession)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(auditCount(account, "PASSKEY_CHANGED", "SUCCESS", null)).isEqualTo(2);
        assertThat(auditCount(account, "PASSKEY_CHANGED", "FAILURE", "invalid_recovery_code"))
                .isEqualTo(1);
        var replacement = new PasskeyTestAuthenticator();
        enroll(recovered, csrf, replacement, "Replacement");
        String userHandle = Objects.requireNonNull(
                accounts.findById(account.getId()).orElseThrow().getPasskeyUserHandle());
        var oldChallenge = verificationOptions(recovered, csrf);
        post("/user/passkeys/verification", recovered, csrf)
                .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                        oldChallenge.challengeId(),
                        original.assertCredential(
                                oldChallenge.optionsJson(), userHandle, true, "https://hephaestus.build", 1)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        var challenge = verificationOptions(recovered, csrf);
        var verified = post("/user/passkeys/verification", recovered, csrf)
                .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                        challenge.challengeId(),
                        replacement.assertCredential(
                                challenge.optionsJson(), userHandle, true, "https://hephaestus.build", 1)))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        String restored = Objects.requireNonNull(verified.getResponseCookies().getFirst(cookie))
                .getValue();
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + restored)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(accounts.findById(account.getId()).orElseThrow().isPasskeyRecoveryRequired())
                .isFalse();
        assertThat(auditCount(account, "PASSKEY_CHANGED", "SUCCESS", null)).isEqualTo(3);
    }

    private void enroll(String token, String csrf, PasskeyTestAuthenticator authenticator, String label)
            throws GeneralSecurityException {
        var options = Objects.requireNonNull(post("/user/passkeys/registration-options", token, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult()
                .getResponseBody());
        post("/user/passkeys", token, csrf)
                .bodyValue(new PasskeyController.RegisterPasskeyRequestDTO(
                        options.challengeId(), authenticator.register(options.optionsJson()), label))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldPreservePasskeyTimeAndAbsoluteDeadlineAcrossRefresh() {
        String token = token(account(), Instant.now().minusSeconds(120));
        var before = decoder.decode(token);
        var result = post("/auth/refresh", token, csrf())
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class);
        String refreshed = Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                .getValue();
        var after = decoder.decode(refreshed);
        assertThat(after.<Long>getClaim("passkey_time")).isEqualTo(before.<Long>getClaim("passkey_time"));
        assertThat(after.getClaimAsString("passkey_credential")).isEqualTo("credential-of-proof");
        assertThat(after.<Long>getClaim("session_exp")).isEqualTo(before.<Long>getClaim("session_exp"));
        client.get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookie + "=" + token)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldRejectExpiredEnrollmentChallenge() {
        var account = account();
        String token = token(account, null);
        UUID tokenId =
                UUID.fromString(Objects.requireNonNull(decoder.decode(token).getId()));
        var challenge = challenges.save(new PasskeyChallenge(
                account, tokenId, "REGISTER", "{}", Instant.now().minusSeconds(1)));
        post("/user/passkeys", token, csrf())
                .bodyValue(new PasskeyController.RegisterPasskeyRequestDTO(challenge.getId(), "{}", "Expired"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldVerifyRealSignatureAndRejectMissingUserVerificationAndUntrustedOrigin() throws GeneralSecurityException {
        var account = account();
        String token = token(account, null);
        String csrf = csrf();
        var authenticator = new PasskeyTestAuthenticator();
        var enrollment = post("/user/passkeys/registration-options", token, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult()
                .getResponseBody();
        Objects.requireNonNull(enrollment);
        post("/user/passkeys", token, csrf)
                .bodyValue(new PasskeyController.RegisterPasskeyRequestDTO(
                        enrollment.challengeId(),
                        authenticator.register(enrollment.optionsJson()),
                        "Test authenticator"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        String userHandle = Objects.requireNonNull(accounts.findById(Objects.requireNonNull(account.getId()))
                .orElseThrow()
                .getPasskeyUserHandle());
        for (boolean verified : new boolean[] {false, true}) {
            var options = verificationOptions(token, csrf);
            String origin = verified ? "https://attacker.example" : "https://hephaestus.build";
            post("/user/passkeys/verification", token, csrf)
                    .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                            options.challengeId(),
                            authenticator.assertCredential(options.optionsJson(), userHandle, verified, origin, 1)))
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
            assertThat(challenges.findById(options.challengeId())).isEmpty();
        }
        var forged = verificationOptions(token, csrf);
        post("/user/passkeys/verification", token, csrf)
                .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                        forged.challengeId(),
                        authenticator.assertCredential(
                                forged.optionsJson(), userHandle, true, "https://hephaestus.build", 1, false)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(challenges.findById(forged.challengeId())).isEmpty();
        var options = verificationOptions(token, csrf);
        var result = post("/user/passkeys/verification", token, csrf)
                .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                        options.challengeId(),
                        authenticator.assertCredential(
                                options.optionsJson(), userHandle, true, "https://hephaestus.build", 1)))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        String verifiedToken = Objects.requireNonNull(
                        result.getResponseCookies().getFirst(cookie))
                .getValue();
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + verifiedToken)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(decoder.decode(verifiedToken).<Long>getClaim("passkey_time")).isPositive();
        // The proof names the credential whose assertion the server checked, so an MCP approval records that one.
        assertThat(decoder.decode(verifiedToken).getClaimAsString("passkey_credential"))
                .isEqualTo(jdbc.queryForObject(
                        "SELECT id FROM passkey_credential WHERE account_id = ?", String.class, account.getId()));
        assertThat(auditCount(account, "PASSKEY_CHANGED", "SUCCESS", null)).isEqualTo(1);
        assertThat(auditCount(account, "PASSKEY_VERIFIED", "SUCCESS", null)).isEqualTo(1);
        client.get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookie + "=" + token)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    /**
     * A passkey change ends every session of the account, and with it every MCP grant, including one whose passkey
     * proof the change makes stale (ADR 0110 decision 8, update of 2026-11-17).
     */
    @Test
    void shouldEndAPasskeyBackedMcpGrantWhenThePasskeySetupChanges() throws GeneralSecurityException {
        var account = accounts.save(new Account("MCP passkey admin"));
        long accountId = Objects.requireNonNull(account.getId());
        String oauth = token(account, null);
        String csrf = csrf();
        var authenticator = new PasskeyTestAuthenticator();
        enroll(oauth, csrf, authenticator, "Laptop");
        String verified = verify(oauth, csrf, account, authenticator, 1);
        String slug = "mcp-passkey-change-" + UUID.randomUUID().toString().substring(0, 8);
        var workspace = WorkspaceTestFixtures.activeWorkspace(slug);
        workspace.setAdminPasskeyRequired(true);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, workspace);
        var membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(WorkspaceRole.ADMIN);
        memberships.saveAndFlush(membership);
        var flow = new McpAuthorizationFlow(client, cookie);
        McpAuthorizationFlow.Tokens mcp = flow.connect(verified, slug);
        UUID grant = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM mcp_client_grant WHERE workspace_id = ? AND client_session_id = ?",
                UUID.class,
                workspace.getId(),
                UUID.fromString(McpAuthorizationFlow.payload(mcp.accessToken())
                        .path("sid")
                        .asString())));
        assertThat(jdbc.queryForObject(
                        "SELECT passkey_credential_id FROM mcp_client_grant WHERE workspace_id = ? AND id = ?",
                        String.class,
                        workspace.getId(),
                        grant))
                .isEqualTo(credentials.findByAccountId(accountId).getFirst().getId());

        patch("/user/passkeys/protection", verified, csrf)
                .bodyValue(new PasskeyController.PasskeyProtectionRequestDTO(false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(jdbc.queryForObject(
                        "SELECT status FROM mcp_client_grant WHERE workspace_id = ? AND id = ?",
                        String.class,
                        workspace.getId(),
                        grant))
                .isEqualTo("REVOKED");
        flow.callTool(mcp.accessToken(), slug, """
                        {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}}
                        """)
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(flow.tokenError(flow.token(flow.refreshForm(mcp.refreshToken()))))
                .isEqualTo("invalid_grant");
    }

    @Test
    void shouldRemoveTheLastPasskeyOnlyOnceProtectionIsOffAndReturnToFirstEnrollment() throws GeneralSecurityException {
        var account = account();
        long accountId = Objects.requireNonNull(account.getId());
        String oauth = token(account, null);
        var signIn = decoder.decode(oauth);
        String csrf = csrf();
        var original = new PasskeyTestAuthenticator();
        enroll(oauth, csrf, original, "Laptop");
        String verified = verify(oauth, csrf, account, original, 1);
        post("/user/passkeys/recovery-codes", verified, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.codes.length()")
                .isEqualTo(10);
        String credentialId = credentials.findByAccountId(accountId).getFirst().getId();

        // Enrollment turned personal protection on: the last passkey stays while it is on.
        delete("/user/passkeys/" + credentialId, verified, csrf)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(credentials.findByAccountId(accountId)).hasSize(1);
        assertThat(recoveryCodeCount(account)).isEqualTo(10);

        var protectionOff = patch("/user/passkeys/protection", verified, csrf)
                .bodyValue(new PasskeyController.PasskeyProtectionRequestDTO(false))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        String off = Objects.requireNonNull(protectionOff.getResponseCookies().getFirst(cookie))
                .getValue();
        String otherSession = token(account, null);
        var pending = verificationOptions(off, csrf);

        var removal = delete("/user/passkeys/" + credentialId, off, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        String removed = Objects.requireNonNull(removal.getResponseCookies().getFirst(cookie))
                .getValue();

        assertThat(credentials.findByAccountId(accountId)).isEmpty();
        assertThat(recoveryCodeCount(account)).isZero();
        assertThat(challenges.findById(pending.challengeId())).isEmpty();
        var stored = accounts.findById(accountId).orElseThrow();
        assertThat(stored.isPasskeyProtectionEnabled()).isFalse();
        assertThat(stored.isPasskeyRecoveryRequired()).isFalse();
        for (String revoked : new String[] {off, otherSession}) {
            client.get()
                    .uri("/user")
                    .header(HttpHeaders.COOKIE, cookie + "=" + revoked)
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }
        // The replacement session keeps the original sign-in and deadline, and no longer holds a passkey factor.
        var replacement = decoder.decode(removed);
        assertThat(replacement.hasClaim("passkey_time")).isFalse();
        assertThat(replacement.hasClaim("passkey_credential")).isFalse();
        assertThat(replacement.<Long>getClaim("auth_time")).isEqualTo(signIn.<Long>getClaim("auth_time"));
        assertThat(replacement.<Long>getClaim("session_exp")).isEqualTo(signIn.<Long>getClaim("session_exp"));
        client.get()
                .uri("/user/passkeys")
                .header(HttpHeaders.COOKIE, cookie + "=" + removed)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.credentials.length()")
                .isEqualTo(0)
                .jsonPath("$.protectionEnabled")
                .isEqualTo(false)
                .jsonPath("$.verified")
                .isEqualTo(false);
        client.get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookie + "=" + removed)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        // The instance still requires a passkey for administration, so admin access waits for a new one.
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + removed)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());

        var next = new PasskeyTestAuthenticator();
        enroll(removed, csrf, next, "Phone");
        String restored = verify(removed, csrf, account, next, 1);
        client.get()
                .uri("/admin/users")
                .header(HttpHeaders.COOKIE, cookie + "=" + restored)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(accounts.findById(accountId).orElseThrow().isPasskeyProtectionEnabled())
                .isTrue();
    }

    @Test
    void shouldKeepTheLastPasskeyWithoutFreshOwnProofOrDuringRecovery() throws GeneralSecurityException {
        var account = account();
        long accountId = Objects.requireNonNull(account.getId());
        String csrf = csrf();
        enroll(token(account, null), csrf, new PasskeyTestAuthenticator(), "Laptop");
        var stored = accounts.findById(accountId).orElseThrow();
        stored.setPasskeyProtectionEnabled(false);
        accounts.saveAndFlush(stored);
        String credentialId = credentials.findByAccountId(accountId).getFirst().getId();

        delete("/user/passkeys/" + credentialId, token(account, Instant.now().minusSeconds(600)), csrf)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());

        var other = account();
        enroll(token(other, null), csrf, new PasskeyTestAuthenticator(), "Other laptop");
        String foreignId = credentials
                .findByAccountId(Objects.requireNonNull(other.getId()))
                .getFirst()
                .getId();
        delete("/user/passkeys/" + foreignId, token(account, Instant.now()), csrf)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(credentials.findByAccountId(other.getId())).hasSize(1);

        var recovering = accounts.findById(accountId).orElseThrow();
        recovering.setPasskeyRecoveryRequired(true);
        accounts.saveAndFlush(recovering);
        delete("/user/passkeys/" + credentialId, token(account, Instant.now()), csrf)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(credentials.findByAccountId(accountId)).hasSize(1);
    }

    @Test
    void shouldKeepRecoveryCodesWhenAnotherPasskeyRemains() throws GeneralSecurityException {
        var account = account();
        long accountId = Objects.requireNonNull(account.getId());
        String oauth = token(account, null);
        String csrf = csrf();
        var laptop = new PasskeyTestAuthenticator();
        enroll(oauth, csrf, laptop, "Laptop");
        String verified = verify(oauth, csrf, account, laptop, 1);
        String laptopId = credentials.findByAccountId(accountId).getFirst().getId();
        enroll(verified, csrf, new PasskeyTestAuthenticator(), "Phone");
        post("/user/passkeys/recovery-codes", verified, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        String phoneId = credentials.findByAccountId(accountId).stream()
                .map(PasskeyCredential::getId)
                .filter(id -> !id.equals(laptopId))
                .findFirst()
                .orElseThrow();

        delete("/user/passkeys/" + phoneId, verified, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(credentials.findByAccountId(accountId))
                .extracting(PasskeyCredential::getId)
                .containsExactly(laptopId);
        assertThat(recoveryCodeCount(account)).isEqualTo(10);
        assertThat(accounts.findById(accountId).orElseThrow().isPasskeyProtectionEnabled())
                .isTrue();
    }

    private WebTestClient.RequestHeadersSpec<?> delete(String path, String token, String csrf) {
        return client.delete()
                .uri(path)
                .header(HttpHeaders.COOKIE, cookie + "=" + token + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
    }

    /** Verifies with {@code authenticator} and returns the session it rotates to. */
    private String verify(
            String token, String csrf, Account account, PasskeyTestAuthenticator authenticator, int counter)
            throws GeneralSecurityException {
        String userHandle = Objects.requireNonNull(accounts.findById(Objects.requireNonNull(account.getId()))
                .orElseThrow()
                .getPasskeyUserHandle());
        var options = verificationOptions(token, csrf);
        var result = post("/user/passkeys/verification", token, csrf)
                .bodyValue(new PasskeyController.VerifyPasskeyRequestDTO(
                        options.challengeId(),
                        authenticator.assertCredential(
                                options.optionsJson(), userHandle, true, "https://hephaestus.build", counter)))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        return Objects.requireNonNull(result.getResponseCookies().getFirst(cookie))
                .getValue();
    }

    private long recoveryCodeCount(Account account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM passkey_recovery_code WHERE account_id = ?", Long.class, account.getId()));
    }

    private PasskeyService.PasskeyOptionsDTO verificationOptions(String token, String csrf) {
        return Objects.requireNonNull(post("/user/passkeys/verification-options", token, csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult()
                .getResponseBody());
    }
}
