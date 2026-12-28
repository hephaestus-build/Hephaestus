package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewJobDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRuntimeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageAttemptDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One review in full, with what its reader sees of it while it runs. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewDetailQueryService {
    private final ReviewLiveQueryService live;
    private final ReviewSummaryQueryService summaries;
    private final ReviewRuntimeQuery runtime;

    public ReviewDetailDTO detailForRequester(long ws, UUID id, long accountId) {
        var state = live.require(new Reader(Route.STAFF, ws, id, null, accountId));
        return detail(ws, summaries.require(ws, id), state);
    }

    /** {@code state} is read before everything else ({@link ReviewLiveQueryService#require}). */
    private ReviewDetailDTO detail(long ws, Review review, ReviewLiveDTO state) {
        var id = review.getId();
        var snapshot = runtime.runtime(ws, id).orElse(null);
        var s = summaries.summary(review);
        boolean shown = s.contentState() == ReviewContentState.SHOWN;
        var runtimeDTO = snapshot == null
                ? null
                : new ReviewRuntimeDTO(snapshot.jobs().stream()
                        .map(j -> new ReviewJobDTO(
                                j.id(),
                                j.status(),
                                j.attempt(),
                                j.processingStatus(),
                                shown ? j.availableAt() : ReviewContentStates.day(j.availableAt()),
                                shown ? j.startedAt() : ReviewContentStates.dayOrNull(j.startedAt()),
                                shown ? j.completedAt() : ReviewContentStates.dayOrNull(j.completedAt()),
                                j.exitCode(),
                                shown ? j.errorMessage() : null,
                                j.traceId()))
                        .toList());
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
                runtimeDTO,
                usage(ws, id),
                null,
                s.progress(),
                s.versionKind(),
                s.audience(),
                s.coverage(),
                s.change(),
                shown ? state : state.statusOnly());
    }

    private ReviewUsageDTO usage(long ws, UUID id) {
        var u = runtime.usage(ws, id);
        return new ReviewUsageDTO(
                u.costUsd() == null ? null : u.costUsd().toPlainString(),
                u.priced(),
                u.includesUpperBound(),
                u.calls(),
                u.inputTokens(),
                u.outputTokens(),
                u.attempts().stream()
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
