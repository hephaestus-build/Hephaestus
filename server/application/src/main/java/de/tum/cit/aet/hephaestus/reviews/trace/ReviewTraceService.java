package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.EvidencePlaceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceContentDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceResultDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceResultDTO.ReviewTraceSubjectDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceResultsDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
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
    static final int RESULT_LIMIT = 200;
    private static final Logger log = LoggerFactory.getLogger(ReviewTraceService.class);

    private final ReviewSummaryQueryService reviews;
    private final ReviewDetailQueryService details;
    private final ReviewResultQueryService results;
    private final ResultRepository resultRows;
    private final ReviewStepQuery steps;
    private final ProductReferenceQuery references;
    private final ResultEvidenceQuery evidence;
    private final FeedbackOfResults feedback;
    private final JsonMapper json;
    private final Counter feedbackFailures;

    ReviewTraceService(
            ReviewSummaryQueryService reviews,
            ReviewDetailQueryService details,
            ReviewResultQueryService results,
            ResultRepository resultRows,
            ReviewStepQuery steps,
            ProductReferenceQuery references,
            ResultEvidenceQuery evidence,
            FeedbackOfResults feedback,
            JsonMapper json,
            MeterRegistry meters) {
        this.reviews = reviews;
        this.details = details;
        this.results = results;
        this.resultRows = resultRows;
        this.steps = steps;
        this.references = references;
        this.evidence = evidence;
        this.feedback = feedback;
        this.json = json;
        this.feedbackFailures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "feedback");
    }

    /** The trace that staff may read. A trial that {@code readerAccountId} did not start reads as unknown. */
    public ReviewTraceDTO forStaff(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.require(workspaceId, reviewId);
        // The work of a person is theirs. Staff learn that a review ran, and nothing that it found (ADR 0125).
        if (review.getAudience() != ReviewAudience.OPERATIONAL)
            return trace(review, review.getStatus(), ReviewContentState.HIDDEN, null);
        var recorded = results(workspaceId, reviewId);
        var given = feedback(workspaceId, reviewId, recorded);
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
            ReviewDetailDTO detail, ReviewTraceResultsDTO results, ReviewTraceFeedbackDTO feedback) {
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
                detail.runtime(),
                detail.cost(),
                detail.usage(),
                results,
                detail.feedbackAfterReview(),
                feedback);
    }

    private ReviewTraceResultsDTO results(long workspaceId, UUID reviewId) {
        var ofReview =
                new ResultQueryFilter(reviewId, null, null, null, null, null, null, null, null, null, null, null, null);
        var page = results.list(workspaceId, ofReview, ResultSort.ACTIONABILITY, PageRequest.ofSize(RESULT_LIMIT));
        var open = page.getContent().stream()
                .filter(result -> !result.withheld())
                .map(ReviewResultDTO::id)
                .toList();
        List<Result> cited = open.isEmpty() ? List.of() : resultRows.findByWorkspaceIdAndIdIn(workspaceId, open);
        Map<UUID, List<JsonNode>> citations = evidence.citations(workspaceId, cited);
        var subjects = subjects(workspaceId, cited);
        var origins = citations.values().stream()
                .flatMap(List::stream)
                .map(ReviewStepsService::origin)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var copies = steps.copiesOfCalls(workspaceId, reviewId, origins);
        var places = new HashMap<UUID, List<EvidencePlaceDTO>>();
        for (var row : cited) {
            places.put(
                    row.getId(),
                    places(citations.getOrDefault(row.getId(), List.of()), row.getEvidenceCopyId(), copies));
        }
        return new ReviewTraceResultsDTO(
                page.getContent().stream()
                        .map(result ->
                                result(result, subjects.get(result.id()), places.getOrDefault(result.id(), List.of())))
                        .toList(),
                page.getTotalElements());
    }

    private Map<UUID, ReviewTraceSubjectDTO> subjects(long workspaceId, List<Result> readable) {
        var people = references.developers(
                workspaceId,
                readable.stream()
                        .map(Result::getDeveloperId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        var subjects = new HashMap<UUID, ReviewTraceSubjectDTO>();
        for (var row : readable) {
            var id = row.getDeveloperId();
            if (id == null) {
                subjects.put(row.getId(), new ReviewTraceSubjectDTO(null));
            } else if (people.containsKey(id)) {
                subjects.put(row.getId(), new ReviewTraceSubjectDTO(people.get(id)));
            }
        }
        return subjects;
    }

    private ReviewTraceResultDTO result(
            ReviewResultDTO result, @Nullable ReviewTraceSubjectDTO subject, List<EvidencePlaceDTO> places) {
        return new ReviewTraceResultDTO(
                result.id(),
                result.practiceSlug(),
                result.item(),
                subject,
                result.outcome(),
                result.severity(),
                result.summary(),
                result.withheld(),
                result.recordedAt(),
                result.problems(),
                places);
    }

    /** None when a citation names no source kind: then ResultPresentation withholds the evidence of a migrated result. */
    private List<EvidencePlaceDTO> places(List<JsonNode> citations, @Nullable UUID copy, Map<UUID, UUID> copies) {
        if (!citations.stream().allMatch(citation -> citation.path("sourceKind").isString())) return List.of();
        return citations.stream()
                .map(node -> {
                    var citation = json.convertValue(node, EvidenceCitationDTO.class);
                    var call = ReviewStepsService.origin(node);
                    return new EvidencePlaceDTO(
                            citation.sourceKind(),
                            citation.path(),
                            citation.side(),
                            citation.startLine(),
                            citation.endLine(),
                            call != null && copy != null && copy.equals(copies.get(call)) ? call : null);
                })
                .distinct()
                .toList();
    }

    private ReviewTraceFeedbackDTO feedback(long workspaceId, UUID reviewId, ReviewTraceResultsDTO results) {
        List<FeedbackOfResults.Piece> pieces;
        try {
            pieces = feedback.forStaff(
                    workspaceId,
                    results.shown().stream().map(ReviewTraceResultDTO::id).toList());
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
                case FeedbackOfResults.OnWork work -> onWork.add(onWork(work));
                case FeedbackOfResults.OnPracticePage page ->
                    onPracticePage.add(new ReviewTraceFeedbackDTO.OnPracticePage(page.feedbackId(), page.resultIds()));
            }
        }
        return new ReviewTraceFeedbackDTO(true, onWork, onPracticePage);
    }

    private static ReviewTraceFeedbackDTO.OnWork onWork(FeedbackOfResults.OnWork work) {
        return new ReviewTraceFeedbackDTO.OnWork(
                work.feedbackId(),
                work.resultIds(),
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
