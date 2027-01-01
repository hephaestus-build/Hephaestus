package de.tum.cit.aet.hephaestus.operations.releases;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.Environment;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class ReleaseAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient client;

    @Autowired
    private RunningRelease running;

    @Autowired
    private ReleaseActivationRepository repository;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private Environment environment;

    @Test
    void shouldRejectAnonymousRequests() {
        client.get()
                .uri("/admin/release")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        // A cookie-less POST is refused by the CSRF filter before authentication is consulted.
        client.post()
                .uri("/admin/release/checks")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithUser
    void shouldRejectWorkspaceMembersWhoAreNotInstanceAdministrators() {
        client.get()
                .uri("/admin/release")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.post()
                .uri("/admin/release/checks")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldReportTheDevelopmentBuildWithoutContactingGitHub() {
        client.get()
                .uri("/admin/release")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectBody()
                .jsonPath("$.running.channel")
                .isEqualTo("DEVELOPMENT")
                .jsonPath("$.status")
                .isEqualTo("NOT_APPLICABLE")
                .jsonPath("$.lastAttempt")
                .doesNotExist();
        client.post()
                .uri("/admin/release/checks")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("NOT_APPLICABLE")
                .jsonPath("$.lastAttempt")
                .doesNotExist();
    }

    @Test
    @WithAdminUser
    void shouldReportWhereTheReleaseRunsAndRecordItsStartOutsideKubernetes() {
        // The test context, like a JAR started outside Kubernetes, sets no HEPHAESTUS_RELEASE_POD: it records its
        // start. A process of its own records here, because the context recorded at its start, before an earlier test
        // cleaned the tables.
        new ReleaseHistory(
                        running,
                        repository,
                        transaction,
                        environment,
                        new StaticListableBeanFactory().getBeanProvider(RolloutReader.class))
                .onApplicationReady();
        client.get()
                .uri("/admin/release")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.running.environment")
                .isEqualTo("local")
                .jsonPath("$.history")
                .isNotEmpty()
                .jsonPath("$.history[0].revision")
                .doesNotExist();
    }
}
