package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class ConfigurationReadinessControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Test
    @WithUser
    void rejectsNonAdmin() {
        webTestClient
                .get()
                .uri("/admin/configuration-readiness")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void returnsStructuredRedactedFactsToAdmin() {
        webTestClient
                .get()
                .uri("/admin/configuration-readiness")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].id")
                .isEqualTo("runtime.roles")
                .jsonPath("$[0].roles[0]")
                .isEqualTo("SERVER")
                .jsonPath("$[?(@.id == 'auth.login-provider')]")
                .exists();
    }
}
