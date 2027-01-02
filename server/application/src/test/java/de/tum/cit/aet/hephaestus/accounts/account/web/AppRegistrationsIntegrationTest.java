package de.tum.cit.aet.hephaestus.accounts.account.web;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class AppRegistrationsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TransactionTemplate purge;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String workspace() {
        var owner = persistUser("app-owner-" + System.nanoTime());
        var workspace = createWorkspace("app-" + System.nanoTime(), "Apps", "apps", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/integration-apps";
    }

    private WebTestClient.ResponseSpec change(String path, Map<String, Object> body) {
        return http.patch()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec remove(String path) {
        return http.delete().uri(path).headers(TestAuthUtils.withCurrentUser()).exchange();
    }

    private static Map<String, String> registration() {
        return Map.of(
                "kind",
                "SLACK",
                "serverUrl",
                "https://slack.com",
                "clientId",
                "app-client",
                "nativeAppId",
                "A" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT),
                "clientSecret",
                "secret-marker",
                "signingSecret",
                "signing-marker");
    }

    @Test
    @WithAdminUser
    void refusesMissingSigningCredentialsAndUnapprovedServersAndScopes() {
        var path = workspace();
        for (String required : List.of("nativeAppId", "signingSecret", "clientSecret")) {
            var body = new HashMap<>(registration());
            body.remove(required);
            http.post()
                    .uri(path)
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
        }
        for (var invalid : List.of(
                Map.of("serverUrl", "https://other.invalid"),
                Map.of("optionalScopes", List.of("admin")),
                Map.of("signingSecret", "invalid\nsecret"),
                Map.of("clientSecret", "s".repeat(4097)))) {
            var body = new HashMap<String, Object>(registration());
            body.putAll(invalid);
            http.post()
                    .uri(path)
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
        }
    }

    @Test
    @WithAdminUser
    void shouldKeepSecretsAndChangesInsideTheWorkspaceThatRegisteredTheApp() {
        var first = workspace();
        var other = workspace();
        var draft = registration();
        var app = Objects.requireNonNull(http.post()
                .uri(first)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(draft)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(IntegrationAppDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(app.enabled()).isTrue();
        assertThat(app.signingSecretSetAt()).isNotNull();
        assertThat(app.connectionCount()).isZero();
        var update = Map.<String, Object>of(
                "version", app.version(), "enabled", false, "signingSecret", "replacement-marker");
        change(other + "/" + app.id(), update).expectStatus().isNotFound();
        var path = first + "/" + app.id();
        var disabled = Objects.requireNonNull(change(path, update)
                .expectStatus()
                .isOk()
                .expectBody(IntegrationAppDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.clientSecretSetAt()).isEqualTo(app.clientSecretSetAt());
        change(path, update).expectStatus().isEqualTo(409);
        change(path, Map.of("version", disabled.version(), "enabled", true))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.enabled")
                .isEqualTo(true);
        var page = http.get()
                .uri(first)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(page)
                .contains(app.id().toString())
                .doesNotContain("secret-marker", "signing-marker", "replacement-marker");
        var outside = http.get()
                .uri(other)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(outside).doesNotContain(app.id().toString());
        // The organization has one row for the server, and each of its workspaces can register an app there.
        http.post()
                .uri(other)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(registration())
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.id")
                .value(String.class, id -> assertThat(id).isNotEqualTo(app.id().toString()));
        remove(other + "/" + app.id()).expectStatus().isNotFound();
        remove(path).expectStatus().isNoContent();
        remove(path).expectStatus().isNotFound();
    }

    @Test
    @WithAdminUser
    void shouldLetAPurgeFinishWhenAnAdminRemovesAnAppOfTheWorkspaceAtTheSameTime() throws Exception {
        var path = workspace();
        var slug = path.substring("/workspaces/".length(), path.lastIndexOf('/'));
        var app = Objects.requireNonNull(http.post()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(registration())
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(IntegrationAppDTO.class)
                .returnResult()
                .getResponseBody());
        long workspaceId = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT id FROM workspace WHERE slug = ?", Long.class, slug));
        // The security context belongs to this thread, so the request of the other thread gets its token now.
        var token = new HttpHeaders();
        TestAuthUtils.withCurrentUser().accept(token);

        try (var pool = Executors.newSingleThreadExecutor()) {
            // A purge selects its workspace before its transaction.
            var removal = OrganizationJobs.workspace(workspaceId)
                    .call(() -> Objects.requireNonNull(purge.execute(status -> {
                        var holder = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        jdbcTemplate.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspaceId);
                        var request = pool.submit(() -> http.delete()
                                .uri(path + "/" + app.id())
                                .headers(headers -> headers.addAll(token))
                                .exchange()
                                .returnResult(Void.class)
                                .getStatus()
                                .value());
                        // The removal now holds the organization and waits for the workspace.
                        await().atMost(Duration.ofSeconds(20))
                                .until(() -> Boolean.TRUE.equals(PostgreSQLTestContainer.ownerJdbc()
                                        .queryForObject(
                                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY (pg_blocking_pids(pid)))",
                                                Boolean.class,
                                                holder)));
                        purgeIdle(lifecycle, slug);
                        return request;
                    })));
            assertThat(removal.get(30, TimeUnit.SECONDS)).isEqualTo(404);
        }

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT count(*) FROM integration_app WHERE id = ?", Long.class, app.id()))
                .isZero();
    }

    @Test
    @WithUser
    void shouldRefuseBothAdministrationScopesToMembers() {
        for (String path : List.of("/admin/integration-apps", "/admin/instance/integration-apps")) {
            http.get()
                    .uri(path)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isForbidden();
            change(path + "/" + UUID.randomUUID(), Map.of("version", 1, "enabled", false))
                    .expectStatus()
                    .isForbidden();
        }
    }
}
