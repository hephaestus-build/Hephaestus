package de.tum.cit.aet.hephaestus.operations.installation.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Anyone reads the public usage page while it is on, and only an organization admin turns it on or off. */
class PublicUsageControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @BeforeEach
    void persistAdmin() {
        persistUser("admin");
    }

    @Test
    void shouldAnswerAnyoneOnlyWhileThePageIsOn() {
        read().isNotFound().expectBody(Void.class);

        turn(true, PublicUsageControllerIntegrationTest::admin).isOk().expectBody(Void.class);
        read().isOk()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, value -> assertThat(value).contains("no-store"))
                .expectBody(PublicUsageDTO.class);

        turn(false, PublicUsageControllerIntegrationTest::admin).isOk().expectBody(Void.class);
        read().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldLetOnlyAnOrganizationAdminChangeThePage() {
        long before = changes();
        turn(true, TestAuthUtils.withCurrentUser()).isForbidden().expectBody(Void.class);
        assertThat(changes()).isEqualTo(before);

        turn(true, PublicUsageControllerIntegrationTest::admin).isOk().expectBody(Void.class);
        assertThat(changes()).isEqualTo(before + 1);
    }

    private StatusAssertions read() {
        return webTestClient.get().uri("/public/usage").exchange().expectStatus();
    }

    private StatusAssertions turn(boolean on, Consumer<HttpHeaders> caller) {
        return webTestClient
                .put()
                .uri("/admin/settings/public-usage")
                .headers(caller)
                .bodyValue(Map.of("allowed", on))
                .exchange()
                .expectStatus();
    }

    private long changes() {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type = 'PUBLIC_USAGE_CHANGED'", Long.class);
        return count == null ? 0 : count;
    }

    private static void admin(HttpHeaders headers) {
        headers.setBearerAuth("mock-jwt-token-for-organization-admin-user");
    }
}
