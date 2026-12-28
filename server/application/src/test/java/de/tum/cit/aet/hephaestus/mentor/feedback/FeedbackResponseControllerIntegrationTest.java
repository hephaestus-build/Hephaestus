package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class FeedbackResponseControllerIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    String route(UUID id) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + id + "/response";
    }

    @Test
    @WithAdminUser
    void ratingKeepsAnswerAndUndoKeepsRating() {
        var row = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var base = route(row.getId()).replace("/response", "");
        client.put()
                .uri(base + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "ADDRESSED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.answerId")
                .exists()
                .jsonPath("$.answeredAt")
                .exists();
        var answer = responses.findCurrent(workspace.getId(), row.getId()).orElseThrow();

        client.put()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("usefulness", "HELPFUL", "note", "Clear next step"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.answerId")
                .isEqualTo(answer.getId().toString())
                .jsonPath("$.ratedAt")
                .exists();
        var rated = responses.findCurrent(workspace.getId(), row.getId()).orElseThrow();
        assertThat(rated.getAnsweredAt()).isEqualTo(answer.getAnsweredAt());

        client.delete()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.answerId")
                .isEqualTo(answer.getId().toString())
                .jsonPath("$.usefulness")
                .doesNotExist()
                .jsonPath("$.ratedAt")
                .doesNotExist()
                .jsonPath("$.ratingNote")
                .doesNotExist();

        client.put()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("usefulness", "HELPFUL", "note", "Clear next step"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        client.delete()
                .uri(base + "/answer/" + UUID.randomUUID())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("ADDRESSED");
        client.delete()
                .uri(base + "/answer/" + answer.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .doesNotExist()
                .jsonPath("$.usefulness")
                .isEqualTo("HELPFUL")
                .jsonPath("$.ratingNote")
                .isEqualTo("Clear next step");
    }

    @Test
    @WithAdminUser
    void anotherDeveloperCannotAnswerOrRateTheFeedback() {
        var row = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        long other = anotherMember("Another recipient");
        jdbc.update(
                "UPDATE feedback SET person_account_id=? WHERE workspace_id=? AND id=?",
                other,
                workspace.getId(),
                row.getId());
        var base = route(row.getId()).replace("/response", "");
        client.put()
                .uri(base + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "DISAGREE"))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.put()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("usefulness", "HELPFUL"))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.delete()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.post()
                .uri(base + "/comment-removal")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(responses.findCurrent(workspace.getId(), row.getId())).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldReturnCompleteResponseAndAppendClearHistory() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, AT);
        client.put()
                .uri(route(parent.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new FeedbackResponseRequestDTO(
                        FeedbackUsefulness.HELPFUL, FeedbackResolution.ADDRESSED, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("ADDRESSED")
                .jsonPath("$.usefulness")
                .isEqualTo("HELPFUL")
                .jsonPath("$.createdAt")
                .exists();
        client.delete()
                .uri(route(parent.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .doesNotExist()
                .jsonPath("$.usefulness")
                .doesNotExist()
                .jsonPath("$.comment")
                .doesNotExist()
                .jsonPath("$.createdAt")
                .exists();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_response WHERE workspace_id=? AND" + " feedback_id=?",
                        Integer.class,
                        workspace.getId(),
                        parent.getId()))
                .isEqualTo(2);
    }

    @Test
    @WithAdminUser
    void shouldHideUnknownVisibilityAndAnotherDevelopersFeedback() {
        var unknown = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        client.get()
                .uri(route(unknown.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        var shown = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        long other = Objects.requireNonNull(persistAccount("Other developer").getId());
        jdbc.update(
                "INSERT INTO"
                        + " membership(workspace_id,account_id,role,joined_at,review_selected,hidden,public_activity_seen)"
                        + " VALUES (?,?,'MEMBER',now(),false,false,false)",
                workspace.getId(),
                other);
        jdbc.update("UPDATE feedback SET person_account_id=? WHERE id=?", other, shown.getId());
        client.get()
                .uri(route(shown.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldSaveADisagreementWithoutAnExplanation() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        client.put()
                .uri(route(parent.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new FeedbackResponseRequestDTO(null, FeedbackResolution.DISAGREE, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("DISAGREE")
                .jsonPath("$.comment")
                .doesNotExist();
        assertThat(jdbc.queryForList(
                        "SELECT resolution,comment FROM feedback_response WHERE workspace_id=? AND feedback_id=?",
                        workspace.getId(),
                        parent.getId()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("resolution")).isEqualTo("DISAGREE");
                    assertThat(row.get("comment")).isNull();
                });
    }

    @Test
    void shouldRejectUnauthenticatedResponseReads() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        client.get()
                .uri(route(parent.getId()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRemoveACommentOnlyWithADisagreementAndOnlyForItsDeveloper() {
        var onWork = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var copy = summary(onWork, FeedbackCopyState.POSTED);
        put(onWork.getId(), FeedbackResolution.ADDRESSED).expectStatus().isBadRequest();

        long other = anotherMember("Other developer");
        jdbc.update("UPDATE feedback SET person_account_id=? WHERE id=?", other, onWork.getId());
        put(onWork.getId(), FeedbackResolution.DISAGREE).expectStatus().isNotFound();

        assertThat(responses.findCurrent(workspace.getId(), onWork.getId())).isEmpty();
        assertThat(copies.findById(copy.getId()).orElseThrow().getRemovalAskedAt())
                .isNull();
    }

    private WebTestClient.ResponseSpec put(UUID id, FeedbackResolution resolution) {
        return client.put()
                .uri(route(id))
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new FeedbackResponseRequestDTO(null, resolution, null, true))
                .exchange();
    }
}
