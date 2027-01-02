package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One piece of feedback that {@link EarlierFeedback} stores, with its sources and copies. */
public record FeedbackDraft(
        UUID id,
        long workspaceId,
        UUID reviewId,
        @Nullable Long itemId,
        long developerId,
        FeedbackDestination destination,
        FeedbackState state,
        @Nullable FeedbackStopReason stopReason,
        @Nullable String body,
        List<FeedbackBasisInput> basis,
        List<FeedbackCopyInput> copies,
        Map<FeedbackCheckStage, FeedbackChecks> checks,
        @Nullable FeedbackCompositionTrace composition) {
    public FeedbackDraft {
        basis = List.copyOf(basis);
        copies = List.copyOf(copies);
        checks = Map.copyOf(checks);
    }
}
