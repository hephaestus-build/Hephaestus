package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewCheckQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.EvidencePlaceDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceChecksDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceContentDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceFeedbackDTO;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One review as one answer: what started it, what came out, the feedback, and the comments on the work. It reads the
 * stored rows and stores nothing.
 *
 * <p>It has no transaction of its own. The feedback is a part that can fail alone, and then the rest still shows.
 */
@Service
@ConditionalOnServerRole
public class ReviewTraceService {
    static final int CHECK_LIMIT = 200;
    private static final Logger log = LoggerFactory.getLogger(ReviewTraceService.class);

    private final ReviewSummaryQueryService reviews;
    private final ReviewDetailQueryService details;
    private final ReviewCheckQueryService checks;
    private final CheckRepository checkRows;
    private final CheckEvidenceQuery evidence;
    private final FeedbackOfChecks feedback;
    private final CheckReaders readers;
    private final JsonMapper json;
    private final Counter feedbackFailures;

    ReviewTraceService(
            ReviewSummaryQueryService reviews,
            ReviewDetailQueryService details,
            ReviewCheckQueryService checks,
            CheckRepository checkRows,
            CheckEvidenceQuery evidence,
            FeedbackOfChecks feedback,
            CheckReaders readers,
            JsonMapper json,
            MeterRegistry meters) {
        this.reviews = reviews;
        this.details = details;
        this.checks = checks;
        this.checkRows = checkRows;
        this.evidence = evidence;
        this.feedback = feedback;
        this.readers = readers;
        this.json = json;
        this.feedbackFailures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "feedback");
    }

    /** The trace that staff may read. A trial that {@code readerAccountId} did not start reads as unknown. */
    public ReviewTraceDTO forStaff(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.require(workspaceId, reviewId);
        // The work of a person is theirs. Staff learn that a review ran, and nothing that it found (ADR 0125).
        if (review.getAudience() != ReviewAudience.OPERATIONAL)
            return trace(review, review.getStatus(), ReviewContentState.HIDDEN, null);
        var recorded = checks(workspaceId, reviewId);
        var given = feedback(workspaceId, reviewId, readerAccountId, recorded);
        var detail = details.detailForRequester(workspaceId, reviewId, readerAccountId);
        return trace(
                review,
                detail.status(),
                detail.contentState(),
                detail.contentState() == ReviewContentState.SHOWN ? content(detail, recorded, given) : null);
    }

    private static ReviewTraceDTO trace(
            Review review, ReviewStatus status, ReviewContentState state, @Nullable ReviewTraceContentDTO content) {
        return new ReviewTraceDTO(
                review.getId(),
                review.getAudience(),
                status,
                ReviewContentStates.day(review.getCreatedAt()),
                state,
                content);
    }

    private static ReviewTraceContentDTO content(
            ReviewDetailDTO detail, ReviewTraceChecksDTO checks, ReviewTraceFeedbackDTO feedback) {
        return new ReviewTraceContentDTO(
                detail.item(),
                detail.itemVersion(),
                detail.origin(),
                detail.startedBy(),
                detail.createdAt(),
                detail.completedAt(),
                detail.stopReason(),
                detail.practices(),
                detail.model(),
                detail.cost(),
                detail.usage(),
                checks,
                detail.feedbackAfterReview(),
                feedback);
    }

    private ReviewTraceChecksDTO checks(long workspaceId, UUID reviewId) {
        var ofReview =
                new CheckQueryFilter(reviewId, null, null, null, null, null, null, null, null, null, null, null, null);
        var page = checks.list(workspaceId, ofReview, CheckSort.ACTIONABILITY, PageRequest.ofSize(CHECK_LIMIT));
        var open = page.getContent().stream()
                .filter(check -> !check.withheld())
                .map(ReviewCheckDTO::id)
                .toList();
        List<ReviewCheck> cited = open.isEmpty() ? List.of() : checkRows.findByWorkspaceIdAndIdIn(workspaceId, open);
        // A check of migrated history can leave a source unnamed. Then CheckPresentation withholds its evidence.
        Map<UUID, List<JsonNode>> citations = evidence.citations(
                workspaceId,
                cited.stream().filter(row -> row.sourceKinds() != null).toList());
        return new ReviewTraceChecksDTO(
                page.getContent().stream()
                        .map(check -> check(check, citations.getOrDefault(check.id(), List.of())))
                        .toList(),
                page.getTotalElements());
    }

    private ReviewTraceCheckDTO check(ReviewCheckDTO check, List<JsonNode> citations) {
        return new ReviewTraceCheckDTO(
                check.id(),
                check.practiceSlug(),
                check.item(),
                check.outcome(),
                check.severity(),
                check.summary(),
                check.withheld(),
                check.recordedAt(),
                check.problems(),
                places(citations));
    }

    private List<EvidencePlaceDTO> places(List<JsonNode> citations) {
        return citations.stream()
                .map(citation -> json.convertValue(citation, EvidenceCitationDTO.class))
                .map(citation -> new EvidencePlaceDTO(
                        citation.sourceKind(),
                        citation.path(),
                        citation.side(),
                        citation.startLine(),
                        citation.endLine()))
                .distinct()
                .toList();
    }

    private ReviewTraceFeedbackDTO feedback(long workspaceId, UUID reviewId, long reader, ReviewTraceChecksDTO checks) {
        var shown = checks.shown().stream().map(ReviewTraceCheckDTO::id).toList();
        List<FeedbackOfChecks.Piece> pieces;
        try {
            pieces = readers.withQuotes(workspaceId, reader, access -> feedback.forStaff(workspaceId, shown, access));
        } catch (RuntimeException failure) {
            feedbackFailures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "work.lookup.failed")
                    .addKeyValue("workspace.id", workspaceId)
                    .addKeyValue("review.id", reviewId)
                    .addKeyValue("work.lookup.part", "feedback")
                    .addKeyValue("error.type", failure.getClass().getName())
                    .setCause(failure)
                    .log("Could not read the feedback of a review");
            return new ReviewTraceFeedbackDTO(false, List.of(), List.of());
        }
        var onWork = new ArrayList<ReviewTraceFeedbackDTO.OnWork>();
        var onPracticePage = new ArrayList<ReviewTraceFeedbackDTO.OnPracticePage>();
        for (var piece : pieces) {
            switch (piece) {
                case FeedbackOfChecks.OnWork work -> onWork.add(onWork(work));
                case FeedbackOfChecks.OnPracticePage page ->
                    onPracticePage.add(new ReviewTraceFeedbackDTO.OnPracticePage(page.feedbackId(), page.checkIds()));
            }
        }
        return new ReviewTraceFeedbackDTO(true, onWork, onPracticePage);
    }

    private static ReviewTraceFeedbackDTO.OnWork onWork(FeedbackOfChecks.OnWork work) {
        return new ReviewTraceFeedbackDTO.OnWork(
                work.feedbackId(),
                work.checkIds(),
                work.state(),
                work.deliveredAt(),
                work.text(),
                work.textHidden(),
                work.copies().stream()
                        .map(copy -> new ReviewTraceFeedbackDTO.Comment(
                                copy.kind(), copy.state(), copy.postedAt(), copy.url()))
                        .toList());
    }
}
