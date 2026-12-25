package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Two admins who remove the last two login providers of the instance at once, so no other provider may be on. {@link
 * LoginProviderAdminControllerIntegrationTest} has the cases of one admin.
 */
class LastLoginProviderIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LoginProviderRepository loginProviders;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    /** Each request alone leaves the other provider, both together would lock everyone out. */
    @Test
    @WithAdminUser
    void keepsOneProviderWhenTheLastTwoAreRemovedAtOnce() throws Exception {
        persistUser("admin");
        List<@Nullable Long> others =
                jdbc.queryForList("UPDATE login_provider SET enabled = false WHERE enabled RETURNING id", Long.class);
        try {
            removeTheLastTwoAtOnce(createGitLab("gitlab-one"), createGitLab("gitlab-two"));

            assertThat(loginProviders.findByEnabledTrueOrderByDisplayNameAsc()).hasSize(1);
        } finally {
            others.forEach(id -> jdbc.update("UPDATE login_provider SET enabled = true WHERE id = ?", id));
        }
    }

    private void removeTheLastTwoAtOnce(String one, String two) throws Exception {
        // The security context belongs to this thread, so the requests of the pool get its token now.
        var token = new HttpHeaders();
        TestAuthUtils.withCurrentUser().accept(token);
        var pool = Executors.newFixedThreadPool(2);
        try (Connection hold = dataSource.getConnection()) {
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
                    .uri("/admin/login-providers/{registrationId}", one)
                    .headers(headers -> headers.addAll(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("enabled", false))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value());
            var deleted = pool.submit(() -> webTestClient
                    .delete()
                    .uri("/admin/login-providers/{registrationId}", two)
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
    }

    private String createGitLab(String prefix) {
        String registrationId = Unique.slug(prefix);
        webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registrationId,
                        "type",
                        "GITLAB",
                        "baseUrl",
                        "https://" + registrationId + ".test",
                        "clientId",
                        "client-id",
                        "clientSecret",
                        "client-secret"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        return registrationId;
    }
}
