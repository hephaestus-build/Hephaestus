package de.tum.cit.aet.hephaestus.mentoring.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackSettingsControllerIntegrationTest extends BaseIntegrationTest {
    private static final String FEEDBACK = "/feedback-settings";
    private static final String REVIEWS = "/admin/review-settings";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    Scenario scenario;
    String admin;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        admin = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldPauseAndResumeSendingAndCountOnlyThePause() {
        get(admin)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.deliveryStatus")
                .isEqualTo("ACTIVE");

        for (String status : new String[] {"PAUSED", "PAUSED", "ACTIVE"})
            patch(admin, FEEDBACK, etag(FEEDBACK), Map.of("deliveryStatus", status))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.deliveryStatus")
                    .isEqualTo(status);

        assertThat(FeedbackSettingsFixtures.pauseCount(scenario.workspace().getId()))
                .isOne();
    }

    @Test
    void shouldSaveBothWhenTwoAdminsChangeDifferentGroupsFromTheSameState() {
        String feedback = etag(FEEDBACK);
        String reviews = etag(REVIEWS);

        String initialFeedback = feedback;
        var pause = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> patch(admin, FEEDBACK, initialFeedback, Map.of("deliveryStatus", "PAUSED"))));
        patch(
                        admin,
                        REVIEWS,
                        reviews,
                        Map.of(
                                "reviewScope",
                                Map.of(
                                        "repositories",
                                        "SELECTED",
                                        "people",
                                        "ALL",
                                        "selectedRepositories",
                                        List.of(),
                                        "accountIds",
                                        List.of())))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewScope.repositories")
                .isEqualTo("SELECTED");
        pause.join().expectStatus().isOk().expectBody(Void.class);
        assertStored("PAUSED");

        // The other order: a change of the review settings leaves the version of the feedback settings alone.
        feedback = etag(FEEDBACK);
        patch(
                        admin,
                        REVIEWS,
                        etag(REVIEWS),
                        Map.of(
                                "reviewScope",
                                Map.of(
                                        "repositories",
                                        "ALL",
                                        "people",
                                        "ALL",
                                        "selectedRepositories",
                                        List.of(),
                                        "accountIds",
                                        List.of())))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        patch(admin, FEEDBACK, feedback, Map.of("deliveryStatus", "ACTIVE"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertStored("ACTIVE");
    }

    /** A send holds the row of the workspace shared while it checks the pause and records the start of a copy. */
    @Test
    void shouldPauseOnlyAfterASendThatPassedTheCheck() {
        String feedback = etag(FEEDBACK);
        long workspaceId = scenario.workspace().getId();

        var pause = new TransactionTemplate(transactions).execute(send -> {
            jdbc.queryForObject("SELECT id FROM workspace WHERE id=? FOR SHARE", Long.class, workspaceId);
            var change = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                    () -> patch(admin, FEEDBACK, feedback, Map.of("deliveryStatus", "PAUSED"))));
            await().atMost(Duration.ofSeconds(10))
                    .pollInSameThread()
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (SELECT FROM pg_locks
                            WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))
                            """, Boolean.class)));
            assertStored("ACTIVE");
            return change;
        });

        pause.join().expectStatus().isOk();
        assertStored("PAUSED");
    }

    @Test
    void shouldRefuseTheSecondChangeOfOneGroupFromTheSameState() {
        String feedback = etag(FEEDBACK);
        patch(admin, FEEDBACK, feedback, Map.of("deliveryStatus", "PAUSED"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        patch(admin, FEEDBACK, feedback, Map.of("deliveryStatus", "ACTIVE"))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);

        assertStored("PAUSED");
    }

    @Test
    void shouldRefuseAChangeThatDoesNotNameTheStateItSaw() {
        http.patch()
                .uri(path(scenario, FEEDBACK))
                .headers(h -> h.setBearerAuth(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("deliveryStatus", "PAUSED"))
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
    }

    @Test
    void shouldLeaveSendingPausedWhenAProgramStillResumesItWithTheReviewSettings() {
        patch(admin, FEEDBACK, etag(FEEDBACK), Map.of("deliveryStatus", "PAUSED"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        patch(admin, REVIEWS, etag(REVIEWS), Map.of("deliveryStatus", "ACTIVE", "deliverToMerged", true))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertStored("PAUSED");
    }

    @Test
    void shouldRefuseAMemberAndTheAdminOfAnotherWorkspace() {
        String etag = etag(FEEDBACK);
        String member =
                "mock-jwt-member-" + data.member(scenario.workspace().getId()).getId();
        String stranger = ReviewIntegrationData.memberToken(data.inAnotherWorkspace(scenario));

        // An admin of another workspace gets the answer of a workspace that does not exist.
        Map.of(member, 403, stranger, 404).forEach((token, status) -> {
            get(token).expectStatus().isEqualTo(status).expectBody(Void.class);
            patch(token, FEEDBACK, etag, Map.of("deliveryStatus", "PAUSED"))
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody(Void.class);
        });

        assertStored("ACTIVE");
    }

    /** An older entry has the pause of sending among the fields of the review settings. */
    @Test
    void shouldShowOldAndNewChangesOfSendingInOneHistory() {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO config_audit_event (organization_id, workspace_id, actor_kind, entity_type, entity_id, action, changed_keys,
                                                old_value, new_value, occurred_at)
                SELECT organization_id, id, 'SYSTEM', 'PRACTICE_REVIEW_SETTINGS', id::text, 'UPDATED',
                       ARRAY['deliveryStatus', 'revision'],
                       '{"revision":1,"cooldownMinutes":null,"defaultFeedbackMode":null,"workCopyEnabled":false}',
                       '{"revision":1,"cooldownMinutes":null,"deliveryStatus":"ACTIVE","deliverToMerged":true}',
                       now() - interval '1 day'
                FROM workspace WHERE id = ?
                """, scenario.workspace().getId());
        patch(admin, FEEDBACK, etag(FEEDBACK), Map.of("deliveryStatus", "PAUSED"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        http.get()
                .uri(path(scenario, "/config-audit?entityType=PRACTICE_REVIEW_SETTINGS&changedKey=deliveryStatus"))
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(2)
                .jsonPath("$.content[0].newValue")
                .value((String value) -> assertThat(value).contains("PAUSED"))
                .jsonPath("$.content[1].newValue")
                .value((String value) -> assertThat(value).contains("deliverToMerged"));
    }

    private void assertStored(String status) {
        assertThat(FeedbackSettingsFixtures.deliveryStatus(scenario.workspace().getId()))
                .isEqualTo(status);
    }

    private static String path(Scenario scenario, String settings) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + settings;
    }

    private WebTestClient.ResponseSpec get(String token) {
        return http.get()
                .uri(path(scenario, FEEDBACK))
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private String etag(String settings) {
        return Objects.requireNonNull(http.get()
                .uri(path(scenario, settings))
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getETag());
    }

    private WebTestClient.ResponseSpec patch(String token, String settings, String etag, Map<String, ?> change) {
        return http.patch()
                .uri(path(scenario, settings))
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.setIfMatch(etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(change)
                .exchange();
    }
}
