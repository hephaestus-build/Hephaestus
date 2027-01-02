package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.evaluation.traces.dto.EvidencePlaceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceCheckDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceChecksDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceContentDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceFeedbackDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRecords;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
@RequiredArgsConstructor
class ReviewTraces {
    private static final Logger log = LoggerFactory.getLogger(ReviewTraces.class);
    private final ReviewRecords records;
    private final JsonMapper json;

    ReviewTraceDTO forStaff(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = records.header(workspaceId, reviewId);
        if (review.audience() != ReviewAudience.OPERATIONAL)
            return new ReviewTraceDTO(
                    reviewId, review.audience(), review.status(), review.day(), ReviewContentState.HIDDEN, null);
        var results = records.results(workspaceId, reviewId);
        var checks = new ReviewTraceChecksDTO(
                results.page().getContent().stream()
                        .map(check -> check(check, results.citations().getOrDefault(check.id(), List.of())))
                        .toList(),
                results.page().getTotalElements());
        var given = feedback(workspaceId, reviewId, readerAccountId, checks);
        var detail = records.detail(workspaceId, reviewId, readerAccountId);
        return new ReviewTraceDTO(
                reviewId,
                review.audience(),
                detail.status(),
                review.day(),
                detail.contentState(),
                detail.contentState() == ReviewContentState.SHOWN ? content(detail, checks, given) : null);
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
            pieces = records.feedback(workspaceId, reader, shown);
        } catch (RuntimeException failure) {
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
