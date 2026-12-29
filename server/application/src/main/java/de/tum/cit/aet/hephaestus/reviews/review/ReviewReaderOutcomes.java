package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.FeedbackReaderOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The outcome of each person's feedback across the places for that person. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewReaderOutcomes {
    private final ReviewJobRepository jobs;

    @Nullable
    FeedbackWriting forPerson(long workspaceId, UUID reviewId, long accountId) {
        return jobs.feedbackReaderOutcomes(workspaceId, reviewId, accountId).stream()
                .filter(row -> !"WITHHELD".equals(row.getOutcome()))
                .map(row -> FeedbackWriting.valueOf(row.getOutcome()))
                .reduce(ReviewReaderOutcomes::combine)
                .orElse(null);
    }

    record PageFailures(boolean planned, Set<Long> people) {}

    PageFailures pageFailures(long workspaceId, UUID reviewId) {
        var outcomes = jobs.feedbackReaderOutcomes(workspaceId, reviewId, null);
        var people = outcomes.stream()
                .filter(row -> "PAGE".equals(row.getPlace())
                        && FeedbackWriting.FAILED.name().equals(row.getOutcome()))
                .map(FeedbackReaderOutcome::getAccountId)
                .collect(Collectors.toUnmodifiableSet());
        return new PageFailures(!outcomes.isEmpty(), people);
    }

    private static FeedbackWriting combine(FeedbackWriting first, FeedbackWriting second) {
        if (first == FeedbackWriting.FAILED || second == FeedbackWriting.FAILED) return FeedbackWriting.FAILED;
        if (first == FeedbackWriting.WRITTEN || second == FeedbackWriting.WRITTEN) return FeedbackWriting.WRITTEN;
        return FeedbackWriting.NOTHING_TO_SAY;
    }
}
