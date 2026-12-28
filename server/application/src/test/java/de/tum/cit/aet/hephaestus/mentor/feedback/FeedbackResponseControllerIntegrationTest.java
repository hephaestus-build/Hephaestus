package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class FeedbackResponseControllerIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    FeedbackResponseService responseService;

    String route(UUID id) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + id;
    }

    @Test
    @WithAdminUser
    void answerKeepsTheEarlierRatingAndItsSeparateNote() {
        var base = route(
                piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT).getId());
        client.put()
                .uri(base + "/rating")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("usefulness", "HELPFUL", "note", "Clear next step"))
                .exchange()
                .expectStatus()
                .isOk();
        client.put()
                .uri(base + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "ADDRESSED", "note", "Added the example"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.comment")
                .isEqualTo("Added the example")
                .jsonPath("$.ratingNote")
                .isEqualTo("Clear next step")
                .jsonPath("$.ratedAt")
                .exists();
    }

    @Test
    @WithAdminUser
    void ratingKeepsAnswerAndUndoKeepsRating() {
        var row = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var base = route(row.getId());
        client.put()
                .uri(base + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "ADDRESSED", "note", "Added the example"))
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
                .exists()
                .jsonPath("$.comment")
                .isEqualTo("Added the example")
                .jsonPath("$.ratingNote")
                .isEqualTo("Clear next step");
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
        var base = route(row.getId());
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
    void shouldHideUnknownVisibilityFromTheRecipient() {
        var unknown = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        answer(unknown.getId(), FeedbackResolution.ADDRESSED).expectStatus().isNotFound();
    }

    @Test
    void shouldRefuseAnAnswerWhenReplacementCommitsWhileTheAnswerWaitsForItsLock() {
        var row = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var transaction = new TransactionTemplate(transactionManager);
        var answerPid = new CompletableFuture<Integer>();
        var result = transaction.execute(status -> {
            feedback.lockByIdAndWorkspaceId(row.getId(), workspace.getId()).orElseThrow();
            var answer = CompletableFuture.supplyAsync(() ->
                    catchThrowable(() -> transaction.executeWithoutResult(ignored -> {
                        answerPid.complete(java.util.Objects.requireNonNull(
                                jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        responseService.answer(
                                workspace.getId(), row.getId(), developerId, FeedbackResolution.ADDRESSED, null);
                    })));
            int pid = answerPid
                    .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .join();
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(
                            jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, pid)));
            jdbc.update(
                    "UPDATE feedback SET state='REPLACED' WHERE workspace_id=? AND id=?",
                    workspace.getId(),
                    row.getId());
            return answer;
        });
        assertThat(java.util.Objects.requireNonNull(result)
                        .orTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                        .join())
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("This feedback is closed.");
        assertThat(responses.findCurrent(workspace.getId(), row.getId())).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldSaveADisagreementWithoutAnExplanation() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        client.put()
                .uri(route(parent.getId()) + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", "DISAGREE"))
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
    void shouldRejectUnauthenticatedAnswers() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        client.put()
                .uri(route(parent.getId()) + "/answer")
                .bodyValue(Map.of("resolution", "ADDRESSED"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRemoveACommentOnlyWithADisagreementAndOnlyForItsDeveloper() {
        var onWork = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var copy = summary(onWork, FeedbackCopyState.POSTED);
        answer(onWork.getId(), FeedbackResolution.ADDRESSED).expectStatus().isOk();
        remove(onWork.getId()).expectStatus().isBadRequest();

        answer(onWork.getId(), FeedbackResolution.DISAGREE).expectStatus().isOk();
        long other = anotherMember("Other developer");
        jdbc.update("UPDATE feedback SET person_account_id=? WHERE id=?", other, onWork.getId());
        remove(onWork.getId()).expectStatus().isNotFound();
        assertThat(copies.findById(copy.getId()).orElseThrow().getRemovalAskedAt())
                .isNull();
    }

    private WebTestClient.ResponseSpec answer(UUID id, FeedbackResolution resolution) {
        return client.put()
                .uri(route(id) + "/answer")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("resolution", resolution))
                .exchange();
    }

    private WebTestClient.ResponseSpec remove(UUID id) {
        return client.post()
                .uri(route(id) + "/comment-removal")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
