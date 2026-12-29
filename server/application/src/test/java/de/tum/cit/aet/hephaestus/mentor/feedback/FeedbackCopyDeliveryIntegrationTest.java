package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.RepeatedSummaryCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackCopyDeliveryIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    RepeatedSummaryCheck repeated;

    @Test
    void shouldRecognizeOnlyConfirmedSummaryWordsForTheSameDeveloperAndWork() {
        prepare(false);
        String body = Objects.requireNonNull(current().getBody());
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body))
                .isFalse();
        sender.send(workspace.getId(), feedbackId);
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body))
                .isTrue();
        assertThat(repeated.repeats(workspace.getId() + 1, itemId, developerId, body))
                .isFalse();
        assertThat(repeated.repeats(workspace.getId(), itemId + 1, developerId, body))
                .isFalse();
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId + 1, body))
                .isFalse();
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body + " Add another test."))
                .isFalse();
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body.replace(" ", "  ") + " \n\n\n"))
                .as("the earlier release stored and posted these words with single spaces")
                .isTrue();
    }

    @Test
    void shouldNotRepeatTheSummaryWordsWhenANoteOfThatFeedbackWasClosedAsFixedWhereThreadsNeverReopen() {
        prepare(true);
        String body = Objects.requireNonNull(current().getBody());
        sender.send(workspace.getId(), feedbackId);
        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body))
                .isTrue();

        // Hephaestus resolved the note's thread on a provider where it never reopens one: the problem came back.
        var note = children().get(1);
        String thread = "gid://gitlab/Discussion/" + note.getId();
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET thread_ref = ? WHERE copy_id = ?", thread, note.getId());
        jdbc.update("""
                WITH decision AS (
                  INSERT INTO feedback_thread_resolution(id,workspace_id,item_id,thread_ref,copy_id,changed_at)
                  VALUES (?,?,?,?,?,now()) RETURNING workspace_id,id)
                INSERT INTO thread_message(workspace_id,id,generation,wanted,seen,resolve_written,reopens,provider)
                SELECT workspace_id,id,1,true,true,true,false,'GITLAB' FROM decision
                """, UUID.randomUUID(), workspace.getId(), itemId, thread, note.getId());

        assertThat(repeated.repeats(workspace.getId(), itemId, developerId, body))
                .isFalse();
    }

    @Test
    void shouldNotTreatUnknownSummaryVisibilityAsARepeatedDeliveredNote() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getDeliveredAt()).isNull();
        assertThat(repeated.repeats(
                        workspace.getId(),
                        itemId,
                        developerId,
                        Objects.requireNonNull(current().getBody())))
                .isFalse();
    }

    @Test
    void shouldCommitEveryPhysicalCopyFenceBeforeCreate() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(current().getDeliveredAt()).isNotNull();
        assertThat(current().getChecks().keySet())
                .contains(FeedbackCheckStage.COMPOSITION, FeedbackCheckStage.AUTOMATIC, FeedbackCheckStage.EGRESS);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getExternalRef()).isEqualTo(copy.getId().toString());
            assertThat(copy.getWriteStartedAt()).isNotNull();
            assertThat(DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker())))
                    .hasValueSatisfying(marker -> {
                        assertThat(marker.gen()).isEqualTo(1);
                        assertThat(marker.part()).isIn("summary", "line-1");
                    });
        });
    }

    @Test
    void shouldKeepTheFrozenCoordinatesAndIdentityWhenTheProviderUsesAFileNoteFallback() {
        prepare(true);
        provider.fallback = true;
        sender.send(workspace.getId(), feedbackId);
        var copy = children().get(1);
        assertThat(copy.getKind()).isEqualTo(FeedbackCopyKind.FILE_NOTE);
        assertThat(copy.getId()).isEqualTo(FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 1));
        assertThat(copy.getPath()).isEqualTo("src/A.java");
        assertThat(copy.getStartLine()).isEqualTo(10);
        assertThat(copy.getEndLine()).isEqualTo(12);
        assertThat(copy.getSide()).isEqualTo(CitationSide.OLD);
        assertThat(DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker())))
                .hasValueSatisfying(marker -> assertThat(marker.part()).isEqualTo("line-1"));
    }

    @Test
    void shouldKeepConfirmedSiblingAppearanceWhileAnotherCopyIsUnknown() {
        prepare(true);
        provider.noteFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        var first = current().getDeliveredAt();
        assertThat(first).isNotNull();
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(repeated.repeats(
                        workspace.getId(),
                        itemId,
                        developerId,
                        Objects.requireNonNull(current().getBody())))
                .isTrue();
        provider.readback = LookupPresence.UNKNOWN;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldKeepTheReasonOnEveryCopyWhenTheWriterStopsBeforeTheFirstFence() {
        prepare(true);
        provider.summaryFailure = Failure.NOT_SENT;
        sender.send(workspace.getId(), feedbackId);

        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getWriteStartedAt()).isNull();
            assertThat(copy.getLastError()).isEqualTo(CopyNotSentReason.DISCUSSION_READ_INCOMPLETE.error());
        });
        provider.summaryFailure = Failure.NONE;
        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getLastError()).isNull();
        });
    }

    @Test
    void shouldFailACopyTheProviderNeverSentOnceTheSendSettles() {
        prepare(true);
        provider.noteFailure = Failure.NOT_SENT;
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getLastError()).isEqualTo(CopyNotSentReason.RATE_LIMITED.error());
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
        assertThat(children().get(1).getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        var first = current().getDeliveredAt();
        assertThat(first).isNotNull();
        provider.noteFailure = Failure.NONE;
        store.retry(workspace.getId(), feedbackId, developerId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    /** The summary was posted before an admin stopped the practice, and its note was not. */
    @Test
    void shouldNotSendTheRestOfPartlyPostedFeedbackWhenItsPracticeWasStopped() {
        prepare(true);
        provider.noteFailure = Failure.NOT_SENT;
        sender.send(workspace.getId(), feedbackId);
        provider.noteFailure = Failure.NONE;
        store.retry(workspace.getId(), feedbackId, developerId);
        when(gate.stoppedSinceReview(any())).thenReturn(true);

        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.noteCreates).isZero();
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(children().get(1).getStopReason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldKeepThePostedCopyRetractedAndRefuseTheRetryWhenThePracticeWasStopped() {
        prepare(true);
        provider.noteFailure = Failure.NOT_SENT;
        sender.send(workspace.getId(), feedbackId);
        provider.noteFailure = Failure.NONE;
        when(gate.stoppedSinceReview(any())).thenReturn(true);

        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .hasMessageContaining("cannot be retried");
        withdraw();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(0).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        restore();
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().get(0).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    @Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void shouldKeepAnUnsentCopyWithdrawnAndMakeItRetryableAfterRestore() {
        prepare(true);
        // The hook runs inside the recipient write; the withdrawal commits on its own, as an admin's would.
        var apart = new TransactionTemplate(transactionManager);
        apart.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        provider.beforeNotes = () -> apart.executeWithoutResult(status -> withdraw());
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(children().get(1).getReadback()).isNull();
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(0).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(provider.noteCreates).isZero();
        var first = current().getDeliveredAt();
        provider.beforeNotes = null;
        restore();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(0).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
        assertThat(children().get(1).getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldKeepPostedFeedbackUnconfirmedWhenNoReadFoundItsNote() {
        prepare(true);
        provider.noteFailure = Failure.BEFORE_CREATE;
        sender.send(workspace.getId(), feedbackId);
        var first = current().getDeliveredAt();
        assertThat(first).isNotNull();
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.FAILED);
        refuseRetry(feedbackId);
    }

    @Test
    void shouldCountTheAgeOnlyOfFeedbackThatStillWaitsForItsComment() {
        prepare(false);
        assertThat(waitsAsTheOldest()).as("planned").isTrue();

        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(waitsAsTheOldest()).as("its write has no known result yet").isTrue();

        provider.physical.clear();
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(waitsAsTheOldest()).as("it ended, and nothing more comes").isFalse();
    }

    /** Whether the freshness reads this feedback when it is older than all other feedback of the instance. */
    private boolean waitsAsTheOldest() {
        Instant oldest = Instant.parse("1971-01-01T00:00:00Z");
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            jdbc.update("UPDATE feedback SET created_at = ? WHERE id = ?", Timestamp.from(oldest), feedbackId);
            Double age = feedback.oldestWaitingOnWorkSeconds();
            return age != null && age > Duration.between(oldest, Instant.now()).toSeconds() - 3_600;
        }));
    }
}
