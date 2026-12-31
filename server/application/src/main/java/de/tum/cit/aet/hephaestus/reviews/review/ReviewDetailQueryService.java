package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageAttemptDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunSummaries;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** One review in full, with what its reader sees of it while it runs. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewDetailQueryService {
    private final ReviewLiveQueryService live;
    private final ReviewSummaryQueryService summaries;
    private final ReviewRuntimeQuery runtime;
    private final ReviewReferences references;
    private final RunSummaries runs;
    private final ReviewRequestTransactions transactions;

    /** The live read can precede a change in content availability. */
    private record Read(
            ReviewLiveDTO state,
            Review review,
            ReviewSummaryDTO summary,
            @Nullable ReviewUsageSnapshot usage,
            @Nullable AccountRefDTO requester) {}

    /** The runs are read in transactions of their own, before and after this one, so that a page holds one connection. */
    public ReviewDetailDTO detailForRequester(long ws, UUID id, long accountId) {
        var jobs = summaries.jobCounts(ws, id);
        var read = transactions.read(() -> {
            var state = live.require(new Reader(Route.STAFF, ws, id, null, accountId));
            var review = summaries.require(ws, id);
            return new Read(
                    state,
                    review,
                    summaries.summary(review, jobs),
                    runtime.usage(ws, id),
                    references.requester(review));
        });
        var review = read.review();
        var state = read.state();
        var usage = read.usage();
        var s = read.summary();
        boolean shown = s.contentState() == ReviewContentState.SHOWN;
        var execution = shown ? runs.summary(review, accountId) : new RunSummaries.Summary(List.of(), List.of());
        return new ReviewDetailDTO(
                s.id(),
                s.contentState(),
                s.kind(),
                s.item(),
                s.itemVersion(),
                s.origin(),
                s.status(),
                s.createdAt(),
                s.completedAt(),
                s.sealedAt(),
                s.startedBy(),
                read.requester(),
                s.batchId(),
                s.orderedAt(),
                s.stopReason(),
                s.practices(),
                s.results(),
                s.feedback(),
                s.feedbackAfterReview(),
                s.jobCount(),
                s.activeJobCount(),
                s.model(),
                ReviewRunDetails.of(
                        review,
                        () -> shown ? review.firstStartedAt() : ReviewContentStates.dayOrNull(review.firstStartedAt())),
                usage == null ? new ReviewCostDTO(null, false, false) : cost(usage),
                usage == null ? null : ReviewRunDetails.of(review, () -> details(usage)),
                s.progress(),
                s.versionKind(),
                s.audience(),
                shown ? state : state.statusOnly(),
                execution.outcomes(),
                execution.runs());
    }

    private static ReviewCostDTO cost(ReviewUsageSnapshot usage) {
        return new ReviewCostDTO(
                usage.costUsd() == null ? null : usage.costUsd().toPlainString(),
                usage.priced(),
                usage.includesUpperBound());
    }

    private static ReviewUsageDTO details(ReviewUsageSnapshot usage) {
        return new ReviewUsageDTO(
                usage.calls(),
                usage.inputTokens(),
                usage.outputTokens(),
                usage.attempts().stream()
                        .map(a -> new ReviewUsageAttemptDTO(
                                a.jobId(),
                                a.attempt(),
                                a.calls(),
                                a.inputTokens(),
                                a.outputTokens(),
                                a.reasoningTokens(),
                                a.cacheReadTokens(),
                                a.cacheWriteTokens(),
                                a.costUsd() == null ? null : a.costUsd().toPlainString(),
                                a.pricingState(),
                                a.includesUpperBound()))
                        .toList());
    }
}
