package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeReviewSettingsControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void settingsExposeFinalModesAndDecimalRevision() {
        get("/practices/review-settings")
                .expectStatus()
                .isOk()
                .expectHeader()
                .exists("ETag")
                .expectBody()
                .jsonPath("$.revision")
                .isEqualTo("0")
                .jsonPath("$.defaultFeedbackMode")
                .isEqualTo("AUTOMATIC")
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(false)
                .jsonPath("$.reviewScope.people")
                .isEqualTo("ALL");
    }

    String etag(String token) {
        return Objects.requireNonNull(
                http.get()
                        .uri(root() + "/practices/review-settings")
                        .headers(h -> h.setBearerAuth(token))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .returnResult(Void.class)
                        .getResponseHeaders()
                        .getETag(),
                "The review settings answer carries an ETag");
    }

    WebTestClient.ResponseSpec patch(String token, Map<String, Object> body) {
        return http.patch()
                .uri(root() + "/practices/review-settings")
                .headers(h -> {
                    h.setBearerAuth(token);
                    h.setIfMatch(etag(ReviewIntegrationData.memberToken(scenario)));
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    @Test
    void anAdminTurnsTheWorkCopyBackOnAndOffAgain() {
        String admin = ReviewIntegrationData.memberToken(scenario);

        patch(admin, Map.of("workCopyEnabled", true))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(true)
                .jsonPath("$.defaultFeedbackModeOverride")
                .isEqualTo("AUTOMATIC");
        patch(admin, Map.of("workCopyEnabled", false))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(false)
                .jsonPath("$.defaultFeedbackMode")
                .isEqualTo("AUTOMATIC");
    }

    @Test
    void aMemberCannotTurnTheWorkCopyOn() {
        var member = data.member(scenario.workspace().getId());

        patch("mock-jwt-member-" + member.getId(), Map.of("workCopyEnabled", true))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        get("/practices/review-settings")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workCopyEnabled")
                .isEqualTo(false);
    }

    @Test
    void approveFirstIsNoLongerAChoice() {
        patch(ReviewIntegrationData.memberToken(scenario), Map.of("defaultFeedbackMode", "APPROVE_FIRST"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void updateWithoutIfMatchIsRejected() {
        http.patch()
                .uri(root() + "/practices/review-settings")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("cooldownMinutes", 30))
                .exchange()
                .expectStatus()
                .isEqualTo(428);
    }

    @Test
    void staleEtagIsRejected() {
        http.patch()
                .uri(root() + "/practices/review-settings")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .header("If-Match", "\"100\"")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("cooldownMinutes", 30))
                .exchange()
                .expectStatus()
                .isEqualTo(409);
    }

    @Test
    void selectedEmptyScopeHasAReadOnlyPreview() {
        http.post()
                .uri(root() + "/practices/review-settings/scope-preview")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "repositories",
                        "SELECTED",
                        "people",
                        "SELECTED",
                        "selectedRepositories",
                        List.of(),
                        "accountIds",
                        List.of()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        get("/practices/review-settings")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewScope.people")
                .isEqualTo("ALL");
    }
}
