package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class FeedbackDecisionErasureIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    FeedbackResponseService responseService;

    @Autowired
    FeedbackCopyCleanupCustody custody;

    @Test
    void shouldPreserveWriteIdentityAcrossAnAcknowledgedFallbackAndPreparationReplay() {
        prepare(true);
        provider.fallback = true;
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        var fallback = children().get(1);
        assertThat(fallback.getKind()).isEqualTo(FeedbackCopyKind.FILE_NOTE);
        assertThat(fallback.getId()).isEqualTo(FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 1));
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children().get(1).getExternalRef()).isEqualTo(fallback.getExternalRef());
        assertThat(children().get(1).getWriteStartedAt()).isEqualTo(fallback.getWriteStartedAt());
    }

    @Test
    void shouldRetainCleanupCustodyAfterAnyPhysicalFence() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(feedbackId)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(children().getFirst().getWriteStartedAt()).isNotNull();
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
    }

    @Test
    void shouldPermitAResponseToAConfirmedSiblingButNotToUnknownAppearanceAlone() {
        prepare(true);
        provider.noteFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        var response = responseService.respond(
                workspace.getId(),
                feedbackId,
                developerId,
                FeedbackResolution.ADDRESSED,
                FeedbackUsefulness.HELPFUL,
                null);
        assertThat(response.resolution()).isEqualTo(FeedbackResolution.ADDRESSED);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
    }

    @Test
    void shouldEndAnEarlierWithdrawalReversalWithoutAWrite() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var copy = children().getFirst();
        withdraw();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical.get(copy.getId())).isEqualTo("This feedback was withdrawn.");
        restore();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical.get(copy.getId())).isEqualTo("This feedback was withdrawn.");
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(1);
        assertThat(children().getFirst().getExternalRef()).isEqualTo(copy.getExternalRef());
        assertThat(children().getFirst().getPostedAt()).isEqualTo(copy.getPostedAt());
    }
}
