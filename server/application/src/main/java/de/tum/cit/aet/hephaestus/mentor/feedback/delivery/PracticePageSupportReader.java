package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageSupportReader {
    private static final Duration LOOKBACK = Duration.ofDays(90);
    private final PreviousPracticePageFeedback previous;
    private final Practices practices;
    private final FeedbackQueryRepository queries;
    private final ReviewContextResults context;
    private final FeedbackReviews reviews;

    public record Selection(Optional<PreviousPracticePageFeedback.Previous> previous, List<Result> evidence) {
        public Selection {
            evidence = List.copyOf(evidence);
        }
    }

    @Transactional(readOnly = true)
    public Selection select(
            long workspaceId,
            long developerId,
            long practiceId,
            UUID reviewId,
            Instant now,
            @Nullable Instant answerAsOf) {
        var practice = Optional.ofNullable(
                        practices.practices(workspaceId, Set.of(practiceId)).get(practiceId))
                .filter(PresentPractice::inUse)
                .orElseThrow();
        var prior = previous.find(workspaceId, developerId, practice.id(), practice.stoppedAt(), now, answerAsOf);
        var window = now.minus(LOOKBACK);
        var since = prior.map(card -> card.nextEvidenceSince(window)).orElse(window);
        var found = queries.findPageSupport(workspaceId, developerId, practiceId, since, ResultMarkKind.INCORRECT);
        return new Selection(prior, context.readAsContext(workspaceId, reviewId, found));
    }

    @Transactional(readOnly = true)
    public boolean isBackfillOnly(long workspaceId, List<Result> support) {
        if (support.isEmpty()) return false;
        if (support.stream().anyMatch(row -> row.getWorkspaceId() != workspaceId))
            throw new IllegalArgumentException("Support must belong to this workspace.");
        var reviewIds = support.stream().map(Result::getReviewId).distinct().toList();
        var facts = reviews.sendFacts(workspaceId, reviewIds);
        if (facts.size() != reviewIds.size())
            throw new NoSuchElementException("Selected support has missing review authority.");
        return facts.stream().allMatch(review -> review.origin() == ReviewOrigin.BACKFILL);
    }
}
