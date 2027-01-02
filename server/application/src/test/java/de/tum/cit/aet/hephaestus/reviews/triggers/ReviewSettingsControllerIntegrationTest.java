package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewSettingsControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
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
    void settingsCarryAnETagAndTheScope() {
        get("/admin/review-settings")
                .expectStatus()
                .isOk()
                .expectHeader()
                .exists("ETag")
                .expectBody()
                .jsonPath("$.reviewScope.people")
                .isEqualTo("ALL")
                .jsonPath("$.on")
                .isEqualTo(true);
    }

    @Test
    void updateWithoutIfMatchIsRejected() {
        http.patch()
                .uri(root() + "/admin/review-settings")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("reviewScope", selected()))
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
    }

    private static Map<String, Object> selected() {
        return Map.of(
                "repositories",
                "SELECTED",
                "people",
                "SELECTED",
                "selectedRepositories",
                List.of(),
                "accountIds",
                List.of());
    }

    private WebTestClient.ResponseSpec change(String token) {
        return http.patch()
                .uri(root() + "/admin/review-settings")
                .headers(h -> h.setBearerAuth(token))
                .header("If-Match", "\"0\"")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("reviewScope", selected()))
                .exchange();
    }

    @Test
    void shouldSaveOneChangeFromTheSameTagAndKeepTheOtherWorkspaceUnchanged() {
        var other = data.inAnotherWorkspace(scenario);
        var admin = ReviewIntegrationData.memberToken(scenario);
        change(admin)
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("ETag", "\"1\"")
                .expectBody()
                .jsonPath("$.reviewScope.people")
                .isEqualTo("SELECTED");
        change(admin).expectStatus().isEqualTo(412).expectBody(Void.class);
        http.get()
                .uri(
                        "/workspaces/{slug}/admin/review-settings",
                        other.workspace().getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("ETag", "\"0\"")
                .expectBody()
                .jsonPath("$.reviewScope.people")
                .isEqualTo("ALL");
    }

    @Test
    void shouldRefuseAMemberAndTheAdminOfAnotherWorkspace() {
        String member =
                "mock-jwt-member-" + data.member(scenario.workspace().getId()).getId();
        String stranger = ReviewIntegrationData.memberToken(data.inAnotherWorkspace(scenario));
        Map.of(member, 403, stranger, 404).forEach((token, status) -> {
            http.get()
                    .uri(root() + "/admin/review-settings")
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody(Void.class);
            change(token).expectStatus().isEqualTo(status).expectBody(Void.class);
            http.post()
                    .uri(root() + "/admin/review-settings/scope-preview")
                    .headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(selected())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody(Void.class);
        });
    }

    @Test
    void shouldShowOldAndNewChangesOfScopeInOneHistory() {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO config_audit_event (organization_id, workspace_id, actor_kind, entity_type, entity_id, action, changed_keys,
                                                old_value, new_value, occurred_at)
                SELECT organization_id, id, 'SYSTEM', 'PRACTICE_REVIEW_SETTINGS', id::text, 'UPDATED',
                       ARRAY['reviewScope.personMode'], '{"reviewScope":{"personMode":"SELECTED"}}',
                       '{"cooldownMinutes":30,"reviewScope":{"personMode":"ALL"}}', now() - interval '1 day'
                FROM workspace WHERE id = ?
                """, scenario.workspace().getId());
        change(ReviewIntegrationData.memberToken(scenario))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        get("/config-audit?entityType=PRACTICE_REVIEW_SETTINGS&changedKey=reviewScope.personMode")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(2)
                .jsonPath("$.content[0].newValue")
                .value((String value) -> assertThat(value).contains("SELECTED").doesNotContain("cooldownMinutes"))
                .jsonPath("$.content[1].newValue")
                .value((String value) -> assertThat(value).contains("cooldownMinutes"));
    }

    @Test
    void selectedEmptyScopeHasAReadOnlyPreview() {
        http.post()
                .uri(root() + "/admin/review-settings/scope-preview")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(selected())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        get("/admin/review-settings")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewScope.people")
                .isEqualTo("ALL");
    }
}
