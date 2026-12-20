package de.tum.cit.aet.hephaestus.mentor.practices.spi;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface FeedbackStore {
    /** Preparation would exceed the review's cumulative history budget. */
    final class ChecksFull extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ChecksFull(String detail) {
            super(detail);
        }
    }

    /** The plan's response cutoff and the practice-page occurrences it could use at preparation. */
    record PageAnswerWindow(Instant asOf, Set<UUID> occurrenceIds) {
        public PageAnswerWindow {
            occurrenceIds = Set.copyOf(occurrenceIds);
        }
    }

    FeedbackCompositionContext compositionContext(long workspaceId, UUID reviewId, List<UUID> admittedResultIds);

    FeedbackCompositionContext compositionContext(
            long workspaceId,
            UUID reviewId,
            List<UUID> admittedResultIds,
            Set<UUID> answeredResultIds,
            Instant answerAsOf);

    PrivateFeedbackProgress privateProgress(
            long workspaceId, UUID reviewId, long developerId, Collection<UUID> admittedResultIds);

    PreparedPackage prepareAll(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window);

    /** Checks a complete package without creating feedback, copies or delivery work. Publication checks it again. */
    void checkPackage(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window);

    FeedbackDecisionOutcome decide(long workspaceId, UUID feedbackId, long actorId, FeedbackDecisionInput input);

    void retry(long workspaceId, UUID feedbackId, long actorId);

    void respond(
            long workspaceId,
            UUID feedbackId,
            long developerId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment);
}
