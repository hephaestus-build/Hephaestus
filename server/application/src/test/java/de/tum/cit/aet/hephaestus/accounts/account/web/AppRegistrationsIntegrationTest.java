package de.tum.cit.aet.hephaestus.accounts.account.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class AppRegistrationsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient http;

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
        return http.delete()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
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
        remove(other + "/" + app.id()).expectStatus().isNotFound();
        remove(path).expectStatus().isNoContent();
        remove(path).expectStatus().isNotFound();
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
