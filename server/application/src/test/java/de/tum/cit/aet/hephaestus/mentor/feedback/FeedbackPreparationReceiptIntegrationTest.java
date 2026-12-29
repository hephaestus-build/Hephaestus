package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceVerifier;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class FeedbackPreparationReceiptIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    ProvenanceVerifier provenance;

    @Autowired
    ResultMarkService markWriter;

    @Test
    void shouldKeepTheOriginalToolWhenPreparationIsReplayedAfterTheSourceDisappears() {
        jdbc.update("""
                WITH tool AS (
                    INSERT INTO identity_provider(type,server_url) VALUES ('GITLAB','https://feedback-origin.example.test')
                    RETURNING id
                ), repo AS (
                    INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                        html_url,pushed_at,visibility)
                    SELECT 1,id,'repo','group/repo',false,false,false,'https://feedback-origin.example.test/group/repo',
                        now(),'PUBLIC' FROM tool RETURNING id,provider_id
                )
                INSERT INTO issue(id,issue_type,native_id,provider_id,repository_id,number,created_at,state,
                    comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits,html_url)
                SELECT i.source_id,'PULL_REQUEST',7,r.provider_id,r.id,7,now(),'OPEN',0,false,false,'Work',false,
                    0,0,0,0,'https://feedback-origin.example.test/group/repo/-/merge_requests/7'
                FROM item i CROSS JOIN repo r WHERE i.workspace_id=? AND i.id=?
                """, workspace.getId(), itemId);
        workflowStore.write(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getItemKind()).isEqualTo("scm.pull_request");
        assertThat(current().getItemTool()).isEqualTo("GITLAB");

        assertThat(jdbc.update(
                        "DELETE FROM issue WHERE id=(SELECT source_id FROM item WHERE workspace_id=? AND id=?)",
                        workspace.getId(),
                        itemId))
                .isOne();
        workflowStore.write(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getItemTool()).isEqualTo("GITLAB");
    }

    @Test
    void shouldRollBackEveryPieceWhenALaterPieceIsInvalid() {
        var proposal = draft(false);
        var invalid = new FeedbackDraft(
                UUID.randomUUID(),
                proposal.workspaceId(),
                proposal.reviewId(),
                proposal.itemId(),
                proposal.developerId() + 1,
                proposal.destination(),
                proposal.state(),
                null,
                "This person has no result in the review.",
                proposal.basis(),
                List.of(),
                Map.of(),
                null,
                null);
        assertThatThrownBy(() -> workflowStore.write(workspace.getId(), reviewId, List.of(proposal, invalid)))
                .hasMessageContaining("one developer");
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(feedback.findById(invalid.id())).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldPersistTheWorkflowBasisAndWriteEachCopyOnce() {
        var proposal = draft(true);
        workflowStore.write(workspace.getId(), reviewId, List.of(proposal));
        assertThat(current().getChecks()).containsKeys(FeedbackCheckStage.COMPOSITION, FeedbackCheckStage.AUTOMATIC);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM feedback WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly("Add a focused regression test.");
        assertThat(jdbc.queryForList(
                        "SELECT result_id FROM text_source WHERE workspace_id=? AND" + " feedback_id=?",
                        UUID.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly(supportingResult.getId());
        assertThat(children())
                .extracting(copy -> copy.getId())
                .containsExactlyElementsOf(
                        proposal.copies().stream().map(FeedbackCopyInput::id).toList());
        assertThat(sends.findById(feedbackId))
                .hasValueSatisfying(send ->
                        assertThat(send.getAction() + "|" + send.getState()).isEqualTo("POST|PENDING"));

        sender.send(workspace.getId(), feedbackId);
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldQueueNoSummaryWriteWhenTheReviewedItemIsAnIssue() {
        reviewAnIssue();
        workflowStore.write(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getState()).isNotEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children())
                .extracting(copy -> copy.getState())
                .doesNotContain(FeedbackCopyState.PLANNED, FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isZero();
    }

    /** An item's kind is immutable, so the issue is its own item with its own review. */
    private void reviewAnIssue() {
        itemKind = "scm.issue";
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.issue',43,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT))));
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        supportingResult = negativeResult();
    }

    /** The stored words carry a record that this instance signed, which marks exactly those words (Art. 50(2)). */
    @Test
    void shouldSignTheWordsItPreparesWithARecordThatVerifies() {
        workflowStore.write(workspace.getId(), reviewId, List.of(draft(true)));

        String record = jdbc.queryForObject(
                "SELECT provenance FROM feedback WHERE workspace_id=? AND id=?",
                String.class,
                workspace.getId(),
                feedbackId);
        var verified = provenance.verify(Objects.requireNonNull(record)).orElseThrow();
        assertThat(verified.kind()).isEqualTo(ProvenanceRecord.Kind.FEEDBACK);
        assertThat(verified.marks("Add a focused regression test.")).isTrue();
        assertThat(verified.marks("Add an unfocused test.")).isFalse();
    }

    /** A preparation that comes late or twice, around a mark that is set and removed. */
    @Test
    void shouldKeepACommentThatAMarkHeldBackUnsentHoweverOftenItIsPrepared() {
        long ws = workspace.getId();
        // A comment on the work reaches the decision on the held results. A conversation is refused before it.
        var piece = draft(false);
        var mark = markSupport();
        workflowStore.write(ws, reviewId, List.of(piece));
        assertThat(current())
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(FeedbackStopReason.RESULT_MARKED_INCORRECT, Feedback::getStopReason);

        markWriter.remove(ws, supportingResult.getId(), mark, developerId, "The claim is verified");
        workflowStore.write(ws, reviewId, List.of(piece));
        assertThat(current())
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(FeedbackStopReason.RESULT_MARKED_INCORRECT, Feedback::getStopReason);
    }

    private UUID markSupport() {
        return markWriter
                .create(
                        workspace.getId(),
                        supportingResult.getId(),
                        ResultMarkKind.INCORRECT,
                        developerId,
                        "The claim is incorrect")
                .getId();
    }

    private Feedback current(UUID id) {
        return feedback.findByIdAndWorkspaceId(id, workspace.getId()).orElseThrow();
    }

    @Test
    void shouldRefuseAPackageForARecipientWhoseProcessingIsSuppressed() {
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developerId);

        assertThatThrownBy(() -> workflowStore.write(workspace.getId(), reviewId, List.of(draft(false))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Recipient processing is suppressed");
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    @Test
    void shouldCountTheSendDeadlineFromTheSealWhenTheWriterFinishesLate() {
        jdbc.update("UPDATE review SET sealed_at = now() - interval '3 hours' WHERE id = ?", reviewId);
        workflowStore.write(workspace.getId(), reviewId, List.of(draft(false)));

        assertThat(jdbc.queryForObject(
                        "SELECT a.expires_at = r.sealed_at + make_interval(secs => ?) AND a.expires_at < now()"
                                + " FROM agent_action a JOIN review r ON r.workspace_id = a.workspace_id"
                                + " WHERE starts_with(a.idempotency_key, ?) AND r.id = ?",
                        Boolean.class,
                        OnWorkCopyDeadline.AFTER_SEAL.toSeconds(),
                        "feedback:" + feedbackId + ":",
                        reviewId))
                .isTrue();
    }

    private FeedbackDraft conversation(long developer) {
        UUID id = FeedbackIds.conversation(workspace.getId(), reviewId, developer, List.of(supportingResult.getId()));
        UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developer,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss a focused regression test.",
                List.of(new FeedbackBasisInput(supportingResult.getId(), null, 0)),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                null,
                null);
    }
}
