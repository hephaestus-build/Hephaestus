package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandSettlement;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** A person's practice feedback whose copy is on the work, and the card's command endpoints. */
@WithAdminUser
abstract class AbstractCardCommandIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    CardCommandSettlement settlement;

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
     * A copy with a summary and a line note that the review's seal sent on its own, and whose first write had not started
     * by its deadline (ADR 0122).
     */
    UUID missed() {
        jdbc.update(
                "UPDATE review SET sealed_at = now() - interval '3 hours' WHERE id = ? AND sealed_at IS NULL",
                reviewId);
        prepare(true);
        ActionTestSupport.endStale(context, newestSend());
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        return page();
    }

    /** A posted copy that its person withdrew from the card. The provider keeps each copy, so a restore can edit it. */
    UUID withdrawn() {
        provider.retraction = CopyUpdateKind.EDITED;
        var page = posted();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "WITHDRAW"));
        run();
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        return page;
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

    /** Cancels the copy's send that has not started, as the outbox does, and leaves its command open. */
    void cancelSend() {
        jdbc.update(
                "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,"
                        + " ended_at = clock_timestamp(), updated_at = clock_timestamp()"
                        + " WHERE workspace_id = ? AND starts_with(idempotency_key, ?)"
                        + " AND state IN ('PROPOSED', 'ADMITTED')",
                workspace.getId(),
                "feedback:" + feedbackId + ":");
    }

    /** Ends the copy's send as its action store would, in the transaction that ends it. */
    void end(ActionStopReason reason, boolean commit) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            settlement.ended(workspace.getId(), feedbackId, reason);
            if (!commit) status.setRollbackOnly();
        });
    }

    /** The practice-page feedback of another review of the same work and person, whose copy is posted. */
    UUID postedOnAnotherReview() {
        var onWork = onAnotherReview(FeedbackState.DELIVERED, FeedbackCopyState.POSTED);
        return page(onWork.getReviewId());
    }

    /** The on-work feedback of another review of the same work and person, with a summary copy. */
    Feedback onAnotherReview(FeedbackState state, FeedbackCopyState copyState) {
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT));
        var onWork = feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), review, developerId))
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .body("Name the failure case.")
                .createdAt(AT)
                .deliveredAt(state == FeedbackState.DELIVERED ? AT : null)
                .build());
        summary(onWork, copyState);
        return onWork;
    }

    JsonNode card(UUID page) {
        return json(client.get()
                .uri(path(page) + "/card")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk());
    }

    JsonNode command(UUID page, UUID operationId) {
        return json(commandOf(page, operationId).expectStatus().isOk());
    }

    WebTestClient.ResponseSpec commandOf(UUID page, UUID operationId) {
        return client.get()
                .uri(path(page) + "/card/commands/" + operationId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    WebTestClient.ResponseSpec send(UUID page, UUID operationId, String revision, String command) {
        return send(page, operationId, revision, command, null);
    }

    WebTestClient.ResponseSpec send(
            UUID page, UUID operationId, String revision, String command, @Nullable UUID problemId) {
        var body = new HashMap<String, Object>(
                Map.of("operationId", operationId, "revision", revision, "command", command));
        if (problemId != null) body.put("problemId", problemId);
        return client.post()
                .uri(path(page) + "/card/commands")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(body)
                .exchange();
    }

    /** The command that the card accepted. */
    JsonNode accepted(WebTestClient.ResponseSpec response) {
        return json(response.expectStatus().isAccepted());
    }

    /** The label code of a command that the card refused. */
    String rejected(WebTestClient.ResponseSpec response) {
        var problem = json(response.expectStatus().isEqualTo(409));
        assertThat(problem.path("type").asString()).endsWith("#card-command-rejected");
        return problem.path("label").path("code").asString();
    }

    JsonNode json(WebTestClient.ResponseSpec response) {
        String body = response.expectBody(String.class).returnResult().getResponseBody();
        return mapper.readTree(Objects.requireNonNull(body));
    }

    /** The rows that a refused command must leave as they were. */
    long writes() {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT (SELECT count(*) FROM card_command WHERE workspace_id=?)"
                                + " + (SELECT count(*) FROM feedback_decision WHERE workspace_id=?)"
                                + " + (SELECT count(*) FROM agent_action WHERE workspace_id=?)",
                        Long.class,
                        workspace.getId(),
                        workspace.getId(),
                        workspace.getId()));
    }

    String path(UUID page) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page;
    }
}
