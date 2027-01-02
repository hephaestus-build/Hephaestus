package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackCopyDeliveryIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Test
    void shouldWithholdCommentsThatTheLastReleasePlannedAndNeverWrote() {
        prepare(true);

        sender.run(feedbackId);

        assertThat(provider.summaryCreates + provider.noteCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getWriteStartedAt()).isNull();
        });
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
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
        provider.readback = LookupPresence.UNKNOWN;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getDeliveredAt()).isEqualTo(first);
        assertThat(provider.summaryCreates).isEqualTo(1);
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
