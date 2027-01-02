package de.tum.cit.aet.hephaestus.accounts.signin.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderDependents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithOrganizationAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Access-control + happy-path for {@code /admin/login-providers}: only an instance admin
 * ({@code app_admin}) may manage login providers, the create response carries the upstream redirect
 * URI, and the sealed client secret is never returned.
 */
class LoginProviderAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private LoginProviderDependents dependents;

    @Autowired
    private LoginProviderRepository loginProviders;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private static final String REFUSED_GITLAB = "https://10.20.30.40";

    @Test
    @WithUser
    void nonAdminCannotListLoginProviders() {
        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithUser
    void nonAdminCannotMutateLoginProviders() {
        // The app_admin gate must guard the destructive endpoints too, not just the list — it fires
        // before any provider lookup, so the result is 403 regardless of whether "github" exists.
        webTestClient
                .patch()
                .uri("/admin/login-providers/github")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", false))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri("/admin/login-providers/github")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithOrganizationAdminUser
    void adminCanCreateAndListWithoutLeakingTheSecret() {
        Map<String, Object> body = Map.of(
                "registrationId",
                "gitlab-actest",
                "type",
                "GITLAB",
                "displayName",
                "ACME GitLab",
                "baseUrl",
                "https://gitlab.acme.test",
                "clientId",
                "acme-client-id",
                "clientSecret",
                "super-secret-value",
                "scopes",
                "read_user");

        webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value("Location", location -> assertThat(location).endsWith("/admin/login-providers/gitlab-actest"))
                .expectBody()
                .jsonPath("$.registrationId")
                .isEqualTo("gitlab-actest")
                .jsonPath("$.baseUrl")
                .isEqualTo("https://gitlab.acme.test")
                .jsonPath("$.redirectUri")
                .value(uri -> assertThat((String) uri).endsWith("/login/oauth2/code/gitlab-actest"))
                .jsonPath("$.clientSecret")
                .doesNotExist();

        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'gitlab-actest')]")
                .exists();
    }

    @Test
    @WithOrganizationAdminUser
    void aRefusedUpdateLeavesNoSuccessOnTheTrail() {
        createGitLabProvider("gitlab-mover", "https://gitlab.mover.test")
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        webTestClient
                .patch()
                .uri("/admin/login-providers/gitlab-mover")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("baseUrl", "https://gitlab.new.test"))
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'gitlab-mover')].baseUrl")
                .isEqualTo("https://gitlab.mover.test");

        assertThat(authEventRepository.findAll())
                .filteredOn(e -> e.getEventType() == AuthEvent.EventType.LOGIN_PROVIDER_UPDATED)
                .isEmpty();
    }

    /** Two admins at once: each request alone leaves the other provider, both together would lock everyone out. */
    @Test
    @WithOrganizationAdminUser
    void keepsOneProviderWhenTheLastTwoAreRemovedAtOnce() throws Exception {
        createProvider("gitlab-one", "GITLAB", "https://gitlab.one.test");
        createProvider("gitlab-two", "GITLAB", "https://gitlab.two.test");
        loginProviders.findAll().stream()
                .filter(provider -> !provider.getRegistrationId().startsWith("gitlab-"))
                .forEach(provider -> {
                    provider.setEnabled(false);
                    loginProviders.saveAndFlush(provider);
                });
        // The security context belongs to this thread, so the requests of the pool get its token now.
        var token = new HttpHeaders();
        TestAuthUtils.withCurrentUser().accept(token);
        var pool = Executors.newFixedThreadPool(2);
        try (Connection hold = Objects.requireNonNull(
                        PostgreSQLTestContainer.ownerJdbc().getDataSource())
                .getConnection()) {
            // The table lock stops the first request after it has the lock of all providers.
            hold.setAutoCommit(false);
            int holder;
            try (var lock = hold.createStatement()) {
                lock.execute("LOCK TABLE login_provider IN EXCLUSIVE MODE");
                try (var pid = lock.executeQuery("SELECT pg_backend_pid()")) {
                    pid.next();
                    holder = pid.getInt(1);
                }
            }
            var disabled = pool.submit(() -> webTestClient
                    .patch()
                    .uri("/admin/login-providers/gitlab-one")
                    .headers(headers -> headers.addAll(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("enabled", false))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value());
            var deleted = pool.submit(() -> webTestClient
                    .delete()
                    .uri("/admin/login-providers/gitlab-two")
                    .headers(headers -> headers.addAll(token))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value());
            // The second request waits for the first one, not only for the table. Without that order, both could count
            // two providers.
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (
                                SELECT 1 FROM pg_stat_activity ahead
                                JOIN pg_stat_activity behind ON ahead.pid = ANY (pg_blocking_pids(behind.pid))
                                WHERE ? = ANY (pg_blocking_pids(ahead.pid)))
                            """, Boolean.class, holder)));
            hold.rollback();

            assertThat(List.of(disabled.get(30, TimeUnit.SECONDS), deleted.get(30, TimeUnit.SECONDS)))
                    .containsOnlyOnce(409);
        } finally {
            pool.shutdownNow();
        }

        assertThat(loginProviders.findByEnabledTrueOrderByDisplayNameAsc()).hasSize(1);
    }

    @Test
    @WithOrganizationAdminUser
    void countsTheActiveAccountsThatSignInOnlyThroughTheProvider() {
        createProvider("gitlab-only", "GITLAB", "https://gitlab.only.test");
        createProvider("gitlab-other", "GITLAB", "https://gitlab.other.test");
        createProvider("gitlab-off", "GITLAB", "https://gitlab.off.test");
        createProvider("slack-team", "SLACK", "https://slack.com");
        setEnabled("gitlab-off", false);
        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'gitlab-off')].use")
                .isEqualTo("SIGN_IN")
                .jsonPath("$[?(@.registrationId == 'slack-team')].use")
                .isEqualTo("LINK_ONLY");
        long only = providers.resolveServerId("GITLAB", "https://gitlab.only.test");
        long other = providers.resolveServerId("GITLAB", "https://gitlab.other.test");
        long off = providers.resolveServerId("GITLAB", "https://gitlab.off.test");
        long slack = providers.resolveServerId("SLACK", "https://slack.com");

        link(persistAccount("Only this provider"), only);
        Account withSlack = persistAccount("Slack cannot sign in");
        link(withSlack, only);
        link(withSlack, slack);
        Account withDisabledProvider = persistAccount("The other provider is disabled");
        link(withDisabledProvider, only);
        link(withDisabledProvider, off);
        Account disconnected = persistAccount("Disconnected the other provider");
        link(disconnected, only);
        disconnect(link(disconnected, other));

        Account withOther = persistAccount("Has another provider");
        link(withOther, only);
        link(withOther, other);
        link(persistAccount("Never used this provider"), other);
        disconnect(link(persistAccount("Disconnected this provider"), only));
        Account blocked = persistAccount("Blocked");
        link(blocked, only);
        blocked.block();
        accountRepository.saveAndFlush(blocked);

        assertThat(dependentAccounts("gitlab-only")).isEqualTo(4);
        assertThat(counted("gitlab-other")).isEqualTo(1);
        assertThat(dependentAccounts("slack-team")).isZero();

        // The other provider no longer signs anyone in, so the account with both has only this one left.
        setEnabled("gitlab-other", false);
        assertThat(dependentAccounts("gitlab-only")).isEqualTo(5);
        // A disabled provider still counts the accounts that have no other one.
        assertThat(counted("gitlab-other")).isEqualTo(1);
    }

    @Test
    @WithOrganizationAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedIsNoOtherWayToSignIn() {
        createProvider("gitlab-only", "GITLAB", "https://gitlab.only.test");
        createProvider("gitlab-moved", "GITLAB", "https://gitlab.moved.test");
        Account account = persistAccount("Has both providers");
        link(account, providers.resolveServerId("GITLAB", "https://gitlab.only.test"));
        link(account, providers.resolveServerId("GITLAB", "https://gitlab.moved.test"));
        assertThat(counted("gitlab-only")).isZero();

        refuseHost("gitlab-moved");
        link(account, providers.resolveServerId("GITLAB", REFUSED_GITLAB));

        assertThat(counted("gitlab-only")).isEqualTo(1);
    }

    @Test
    @WithOrganizationAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedDoesNotLetTheLastProviderGo() {
        createProvider("gitlab-last", "GITLAB", "https://gitlab.last.test");
        createProvider("gitlab-moved", "GITLAB", "https://gitlab.moved.test");
        refuseHost("gitlab-moved");

        webTestClient
                .patch()
                .uri("/admin/login-providers/gitlab-last")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", false))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/admin/login-providers/gitlab-last")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        // The refused provider signs in nobody, so it can go.
        setEnabled("gitlab-moved", false);
        assertThat(loginProviders.findByRegistrationId("gitlab-last"))
                .hasValueSatisfying(last -> assertThat(last.isEnabled()).isTrue());
    }

    @Test
    @WithOrganizationAdminUser
    void aProviderThatNobodyUsedHasNoDependentAccounts() {
        createProvider("gitlab-new", "GITLAB", "https://gitlab.new.test");

        assertThat(dependentAccounts("gitlab-new")).isZero();
        getDependentAccounts("no-such-provider").expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    @WithUser
    void nonAdminCannotCountDependentAccounts() {
        getDependentAccounts("github").expectStatus().isForbidden().expectBody(Void.class);
    }

    /** Gives a stored provider an address that the current list of hosts refuses. A new provider cannot have one. */
    private void refuseHost(String registrationId) {
        long server = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO integration_server(organization_id,type,server_url)
                SELECT organization_id,type,? FROM login_provider WHERE registration_id=? RETURNING id
                """, Long.class, REFUSED_GITLAB, registrationId));
        UUID app = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO integration_app(id,organization_id,server_id,client_id,client_secret,scopes,version)
                SELECT ?,p.organization_id,?,a.client_id,a.client_secret,a.scopes,0
                FROM login_provider p JOIN integration_app a ON a.id=p.app_id WHERE p.registration_id=?
                """, app, server, registrationId);
        jdbc.update(
                "UPDATE login_provider SET server_id=?,app_id=?,base_url=? WHERE registration_id=?",
                server,
                app,
                REFUSED_GITLAB,
                registrationId);
    }

    private WebTestClient.ResponseSpec getDependentAccounts(String registrationId) {
        return webTestClient
                .get()
                .uri("/admin/login-providers/{registrationId}/dependent-accounts", registrationId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private long counted(String registrationId) {
        return dependents.countAccountsWithoutOtherSignIn(registrationId);
    }

    /** The count as the response shows it. */
    private long dependentAccounts(String registrationId) {
        var answer = getDependentAccounts(registrationId)
                .expectStatus()
                .isOk()
                .expectBody(LoginProviderAdminController.LoginProviderDependentAccountsDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(answer).count();
    }

    private Identity link(Account account, long serverId) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(serverId);
        identity.setProviderUserKey("subject-" + account.getId());
        return identities.saveAndFlush(identity);
    }

    private void disconnect(Identity identity) {
        identity.setDisabledAt(Instant.now());
        identities.saveAndFlush(identity);
    }

    private void createProvider(String registrationId, String type, String baseUrl) {
        webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registrationId,
                        "type",
                        type,
                        "baseUrl",
                        baseUrl,
                        "clientId",
                        "client-id",
                        "clientSecret",
                        "client-secret"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
    }

    private void setEnabled(String registrationId, boolean enabled) {
        webTestClient
                .patch()
                .uri("/admin/login-providers/{registrationId}", registrationId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", enabled))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec createGitLabProvider(String registrationId, String baseUrl) {
        return webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registrationId,
                        "type",
                        "GITLAB",
                        "displayName",
                        "Duplicate GitLab",
                        "baseUrl",
                        baseUrl,
                        "clientId",
                        "acme-client-id",
                        "clientSecret",
                        "super-secret-value",
                        "scopes",
                        "read_user"))
                .exchange();
    }
}
