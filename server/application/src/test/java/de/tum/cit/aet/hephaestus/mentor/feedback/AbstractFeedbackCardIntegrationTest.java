package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** A person's practice feedback whose copy is on the work, and the card that shows it. */
@WithAdminUser
abstract class AbstractFeedbackCardIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {

    @Autowired
    WebTestClient client;

    /** The practice-page feedback of the review whose copy {@link #prepare} composed; the card takes the work from it. */
    UUID page() {
        return page(reviewId);
    }

    UUID page(UUID review) {
        var page = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(review)
                .developerId(developerId)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.DELIVERED)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build();
        return feedback.saveAndFlush(page).getId();
    }

    /** A copy with a summary and a line note, both posted on the work. */
    UUID posted() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        return page();
    }

    /**
     * A copy with a summary and a line note that the review sent on its own, and whose first write had not started by its
     * deadline (ADR 0122).
     */
    UUID missed() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // A stored result never changes, so the write passes the guard of the table.
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update("UPDATE result SET recorded_at = now() - interval '3 hours' WHERE review_id = ?", reviewId);
        });
        prepare(true);
        ActionTestSupport.endStale(context, newestSend());
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        return page();
    }

    /** Runs the copy's due send. */
    void run() {
        due();
        sender.send(workspace.getId(), feedbackId);
    }

    /** The newest send of the copy. A post or edit runs on its work-target lane, so the key names the copy. */
    UUID newestSend() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)"
                        + " ORDER BY created_at DESC, id DESC LIMIT 1",
                UUID.class,
                workspace.getId(),
                "feedback:" + feedbackId + ":"));
    }

    /** The practice-page feedback of another review of the same work and person, whose copy is posted. */
    UUID postedOnAnotherReview() {
        var onWork = onAnotherReview(FeedbackState.DELIVERED, FeedbackCopyState.POSTED);
        return page(onWork.getReviewId());
    }

    JsonNode card(UUID page) {
        return json(client.get()
                .uri(path(page) + "/card")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
    }

    JsonNode json(WebTestClient.ResponseSpec response) {
        String body = response.expectBody(String.class).returnResult().getResponseBody();
        return mapper.readTree(Objects.requireNonNull(body));
    }

    /** The rows that a read must leave as they were. */
    long writes() {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT (SELECT count(*) FROM feedback_decision WHERE workspace_id=?)"
                                + " + (SELECT count(*) FROM agent_action WHERE workspace_id=?)",
                        Long.class,
                        workspace.getId(),
                        workspace.getId()));
    }

    String path(UUID page) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page;
    }
}
