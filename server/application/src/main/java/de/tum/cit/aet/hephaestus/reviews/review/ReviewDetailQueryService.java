package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewIssueNotes;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewJobDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRuntimeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageAttemptDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import java.util.List;
import java.util.Objects;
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
    private final ReviewReferences references;
    private final ReviewRuntimeQuery runtime;
    private final ReviewIssueNotes issues;

    public ReviewDetailDTO detailForRequester(long ws, UUID id, long accountId) {
        var state = live.require(new Reader(Route.STAFF, ws, id, null, accountId));
        return detail(ws, summaries.require(ws, id), false, state);
    }

    /**
     * The detail of a team review on its team's member routes, as {@link ReviewSummaryQueryService#memberSummaries} reads it.
     *
     * @throws EntityNotFoundException if the reader may not read the team's review, as for an unknown review
     */
    public ReviewDetailDTO memberDetail(long ws, UUID id, long accountId) {
        var state = live.require(new Reader(Route.TEAM, ws, id, null, accountId));
        return detail(ws, summaries.require(ws, id), true, state);
    }

    /**
     * {@code state} is read before everything else ({@link ReviewLiveQueryService#require}), so it can still hold
     * content that ended since.
     */
    private ReviewDetailDTO detail(long ws, Review review, boolean member, ReviewLiveDTO state) {
        var id = review.getId();
        // A job's error text can quote the reviewed work. Load it before the summary checks attribution.
        var snapshot = member
                ? null
                : ReviewRunDetails.of(review, () -> runtime.runtime(ws, id).orElse(null));
        var notes = issues.forReview(ws, id, !member);
        var s = summary(ws, review, member);
        // The version can end after the summary read it, while a restriction lifts before the attribution check. An
        // ended version stays ended, so the summary read again projects every field, the snapshot's error text too, as
        // unavailable.
        if (s.contentState() == ReviewContentState.SHOWN && !references.available(ws, review))
            s = summary(ws, review, member);
        boolean shown = s.contentState() == ReviewContentState.SHOWN;
        boolean hidden = s.contentState() == ReviewContentState.HIDDEN;
        var runtimeDTO = snapshot == null
                ? null
                : new ReviewRuntimeDTO(
                        hidden ? ReviewContentStates.dayOrNull(review.firstStartedAt()) : review.firstStartedAt(),
                        snapshot.jobs().stream()
                                .map(j -> new ReviewJobDTO(
                                        j.id(),
                                        j.status(),
                                        j.attempt(),
                                        j.processingStatus(),
                                        hidden ? ReviewContentStates.day(j.availableAt()) : j.availableAt(),
                                        hidden ? ReviewContentStates.dayOrNull(j.startedAt()) : j.startedAt(),
                                        hidden ? ReviewContentStates.dayOrNull(j.completedAt()) : j.completedAt(),
                                        j.exitCode(),
                                        shown ? j.errorMessage() : null,
                                        j.traceId()))
                                .toList());
        var usage = member ? null : runtime.usage(ws, id);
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
                member ? null : references.requester(review),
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
                usage == null ? new ReviewCostDTO(null, false, false) : cost(usage),
                usage == null ? null : ReviewRunDetails.of(review, () -> details(usage)),
                null,
                s.progress(),
                s.setup(),
                s.versionKind(),
                s.audience(),
                s.reviewedVersion(),
                s.coverage(),
                s.change(),
                shown ? state : state.statusOnly(),
                shown ? notes : List.of());
    }

    private ReviewSummaryDTO summary(long ws, Review review, boolean member) {
        var page = List.of(review);
        var read = member ? summaries.memberSummaries(ws, page) : summaries.summaries(ws, page);
        return Objects.requireNonNull(read.get(review.getId()));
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
