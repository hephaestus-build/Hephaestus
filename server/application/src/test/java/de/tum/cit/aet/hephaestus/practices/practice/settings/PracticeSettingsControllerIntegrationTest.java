package de.tum.cit.aet.hephaestus.practices.practice.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeSettingsControllerIntegrationTest extends BaseIntegrationTest {
    private static final String PRACTICES = "/practice-settings";
    private static final String REVIEWS = "/admin/review-settings";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;
    String admin;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        admin = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldShowAutomaticWithoutACopyForAWorkspaceThatNeverChose() {
        get(admin)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.defaultFeedbackMode")
                .isEqualTo("AUTOMATIC")
                .jsonPath("$.defaultFeedbackModeOverride")
                .isEmpty()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(false);
    }

    @Test
    void shouldTurnTheWorkCopyOnAndOffAgainAndClearTheDefault() {
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("workCopyEnabled", true))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(true)
                .jsonPath("$.defaultFeedbackModeOverride")
                .isEqualTo("AUTOMATIC");
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("workCopyEnabled", false))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(false)
                .jsonPath("$.defaultFeedbackMode")
                .isEqualTo("AUTOMATIC");
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("reset", List.of("DEFAULT_FEEDBACK_MODE")))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.defaultFeedbackModeOverride")
                .isEmpty();
    }

    @Test
    void shouldSaveBothWhenTwoAdminsChangeDifferentGroupsFromTheSameState() {
        String practices = etag(PRACTICES);
        String reviews = etag(REVIEWS);

        patch(admin, PRACTICES, practices, Map.of("defaultFeedbackMode", "ON_REQUEST"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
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

        assertStoredMode("ON_REQUEST");
    }

    @Test
    void shouldRefuseTheSecondChangeOfOneGroupFromTheSameState() {
        String practices = etag(PRACTICES);
        patch(admin, PRACTICES, practices, Map.of("defaultFeedbackMode", "ON_REQUEST"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        patch(admin, PRACTICES, practices, Map.of("defaultFeedbackMode", "OFF"))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);

        assertStoredMode("ON_REQUEST");
    }

    @Test
    void shouldRefuseAChangeThatDoesNotNameTheStateItSaw() {
        http.patch()
                .uri(path(scenario, PRACTICES))
                .headers(h -> h.setBearerAuth(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("defaultFeedbackMode", "OFF"))
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
    }

    @Test
    void shouldLeaveTheDefaultAloneWhenAProgramStillSendsItWithTheReviewSettings() {
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("defaultFeedbackMode", "ON_REQUEST"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        patch(admin, REVIEWS, etag(REVIEWS), Map.of("defaultFeedbackMode", "OFF", "workCopyEnabled", true))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        patch(admin, REVIEWS, etag(REVIEWS), Map.of("reset", List.of("DEFAULT_FEEDBACK_MODE")))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertStoredMode("ON_REQUEST");
    }

    @Test
    void shouldRefuseApproveFirst() {
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("defaultFeedbackMode", "APPROVE_FIRST"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseAMemberAndTheAdminOfAnotherWorkspace() {
        String etag = etag(PRACTICES);
        String member =
                "mock-jwt-member-" + data.member(scenario.workspace().getId()).getId();
        String stranger = ReviewIntegrationData.memberToken(data.inAnotherWorkspace(scenario));

        // An admin of another workspace gets the answer of a workspace that does not exist.
        Map.of(member, 403, stranger, 404).forEach((token, status) -> {
            get(token).expectStatus().isEqualTo(status).expectBody(Void.class);
            patch(token, PRACTICES, etag, Map.of("defaultFeedbackMode", "OFF"))
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody(Void.class);
        });

        assertStoredMode(null);
    }

    /** An older entry has the default among the fields of the review settings. */
    @Test
    void shouldShowOldAndNewChangesOfTheDefaultInOneHistory() {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO config_audit_event (workspace_id, actor_kind, entity_type, entity_id, action, changed_keys,
                                                old_value, new_value, occurred_at)
                SELECT id, 'SYSTEM', 'PRACTICE_REVIEW_SETTINGS', id::text, 'UPDATED',
                       ARRAY['defaultFeedbackMode', 'workCopyEnabled'],
                       '{"revision":1,"cooldownMinutes":null,"defaultFeedbackMode":null,"workCopyEnabled":false}',
                       '{"revision":1,"cooldownMinutes":null,"defaultFeedbackMode":"AUTOMATIC","workCopyEnabled":true}',
                       now() - interval '1 day'
                FROM workspace WHERE id = ?
                """, scenario.workspace().getId());
        patch(admin, PRACTICES, etag(PRACTICES), Map.of("defaultFeedbackMode", "OFF"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        http.get()
                .uri(path(scenario, "/config-audit?entityType=PRACTICE_REVIEW_SETTINGS&changedKey=defaultFeedbackMode"))
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(2)
                .jsonPath("$.content[0].newValue")
                .value((String value) -> assertThat(value).contains("OFF"))
                .jsonPath("$.content[1].newValue")
                .value((String value) -> assertThat(value).contains("AUTOMATIC"));
    }

    private void assertStoredMode(@Nullable String mode) {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT default_feedback_mode FROM practice_settings WHERE workspace_id = ?",
                                String.class,
                                scenario.workspace().getId()))
                .isEqualTo(mode);
    }

    private static String path(Scenario scenario, String settings) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + settings;
    }

    private WebTestClient.ResponseSpec get(String token) {
        return http.get()
                .uri(path(scenario, PRACTICES))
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
