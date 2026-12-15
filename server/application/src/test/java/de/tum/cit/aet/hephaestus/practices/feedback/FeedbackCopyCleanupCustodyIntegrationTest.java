package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class FeedbackCopyCleanupCustodyIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackCopyCleanupCustody custody;

    @Test
    void shouldRetainUnknownCopyCustodyUntilAReceiptOrProvedAbsenceExists() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .isInstanceOf(ResponseStatusException.class)
                .as("the refusal names the copy, its feedback, review and workspace, and the delivery check")
                .hasMessageContaining("Feedback copy " + copy.getId())
                .hasMessageContaining("of feedback " + parent.getId())
                .hasMessageContaining("in review " + parent.getReviewId())
                .hasMessageContaining("(workspace " + workspace.getId() + ")")
                .hasMessageContaining("select Check delivery")
                .hasMessageContaining("/practices/reviews/feedback/" + parent.getId() + "/recheck");
        assertThat(feedback.expiredIds(workspace.getId(), AT, 100))
                .as("retention reads the same rule")
                .doesNotContain(parent.getId());
        assertThat(copies.findById(copy.getId())).isPresent();
        copies.recordAbsent(workspace.getId(), parent.getId(), copy.getId(), "Exact provider readback");
        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .doesNotThrowAnyException();
        assertThat(feedback.expiredIds(workspace.getId(), AT, 100)).contains(parent.getId());
    }

    @Test
    void shouldEraseACopyThatReadbackProvedAbsentAndTheGateThenWithheld() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        copies.withholdAbsent(
                workspace.getId(), parent.getId(), copy.getId(), FeedbackStopReason.REVIEWED_VERSION_CHANGED.name());

        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .doesNotThrowAnyException();
        assertThat(feedback.expiredIds(workspace.getId(), AT, 100)).contains(parent.getId());
    }

    /** Only a conversation copy that a receipt settled passes with an error; a provider write still needs custody. */
    @Test
    void shouldRetainAnUnknownProviderWriteAlsoWhenItRecordedAnError() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var id = FeedbackIds.copy(parent.getId(), FeedbackCopyKind.SUMMARY, 0);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .kind(FeedbackCopyKind.SUMMARY)
                .position(0)
                .state(FeedbackCopyState.WRITE_STARTED)
                .writeKey(id.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(id))
                .writeStartedAt(AT)
                .lastError("The provider did not answer")
                .createdAt(AT)
                .build());

        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(feedback.expiredIds(workspace.getId(), AT, 100)).doesNotContain(parent.getId());
    }
}
