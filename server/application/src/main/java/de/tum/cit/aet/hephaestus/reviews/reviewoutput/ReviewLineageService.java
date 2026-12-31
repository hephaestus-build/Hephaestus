package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageEdgeDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageNodeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.LineageKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewLineageService {
    private static final int LIMIT = 100;
    private final ReviewRepository reviews;
    private final WorkReadAccess access;
    private final ResultRepository results;
    private final SightingRepository sightings;
    private final ProblemRecords problemRecords;
    private final ReviewLineageRepository lineage;
    private final ReviewSummaryQueryService reviewQuery;
    private final ResultViewQuery views;
    private final ReviewResultQueryService resultQuery;
    private final ProductReferenceQuery references;
    private final EvidenceAuthorization authorization;

    /** The lineage that {@code readerAccountId} may read. A trial that the reader may not read reads as unknown. */
    public ReviewLineageDTO graph(long ws, ReviewLineageFilterParams filter, long readerAccountId) {
        var kind = filter.kind();
        var itemId = filter.itemId();
        var reviewId = filter.reviewId();
        var resultId = filter.resultId();
        var problemId = filter.problemId();
        var feedbackId = filter.feedbackId();
        if (Stream.of(itemId, reviewId, resultId, problemId, feedbackId)
                        .filter(Objects::nonNull)
                        .count()
                != 1) throw new InvalidInputException("Select exactly one lineage record.");
        Object root = switch (kind) {
            case ITEM -> itemId;
            case REVIEW -> reviewId;
            case RESULT -> resultId;
            case PROBLEM -> problemId;
            case FEEDBACK -> feedbackId;
        };
        if (root == null) throw new InvalidInputException("The selected id must match the lineage kind.");
        var nodes = new LinkedHashMap<String, ReviewLineageNodeDTO>();
        var edges = new ArrayList<ReviewLineageEdgeDTO>();
        var reviewIds = new LinkedHashSet<UUID>();
        var resultIds = new LinkedHashSet<UUID>();
        var feedbackIds = new LinkedHashSet<UUID>();
        // A board review reads as unknown (ADR 0167 decision 3).
        if (kind == LineageKind.ITEM) {
            var item = references
                    .items(ws, List.of(Objects.requireNonNull(itemId)))
                    .get(itemId);
            if (item == null) throw missing(root);
            nodes.put(key(kind, root), new ReviewLineageNodeDTO(key(kind, root), kind, item, null, null, null, null));
            reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(ws, itemId).stream()
                    .filter(review -> staffLineage(review, readerAccountId))
                    .limit(LIMIT)
                    .map(r -> r.getId())
                    .forEach(reviewIds::add);
        }
        if (kind == LineageKind.REVIEW) {
            reviewIds.add(Objects.requireNonNull(reviewId));
            var review = reviewQuery.require(ws, reviewId);
            // A trial writes no result, so only an item or a review id leads to one.
            if (!staffLineage(review, readerAccountId))
                throw new EntityNotFoundException("Review", reviewId.toString());
        }
        if (kind == LineageKind.PROBLEM) {
            // A problem has one id in each result that saw it, so it leads to each of them that Practice reviews show.
            var saw = sightings.findByWorkspaceIdAndProblemIdIn(ws, List.of(Objects.requireNonNull(problemId))).stream()
                    .filter(Sighting::isSeen)
                    .map(Sighting::getResultId)
                    .toArray(UUID[]::new);
            results.findIdsForStaff(ws, saw).stream().limit(LIMIT).forEach(resultIds::add);
            if (resultIds.isEmpty()) throw missing(root);
        }
        if (kind == LineageKind.RESULT) resultIds.add(Objects.requireNonNull(resultId));
        if (kind == LineageKind.FEEDBACK) {
            var id = Objects.requireNonNull(feedbackId);
            feedbackIds.add(id);
            if (lineage.findFeedback(ws, feedbackIds).isEmpty()) throw missing(id);
            lineage.findBindings(ws, feedbackIds).forEach(row -> resultIds.add(row.getResultId()));
        }
        for (var id : List.copyOf(resultIds)) {
            var result = results.findForStaff(id, ws).orElseThrow(() -> missing(root));
            reviewIds.add(result.getReviewId());
        }
        var refs = reviewQuery.refs(
                ws, reviewIds.stream().map(id -> reviewQuery.require(ws, id)).toList(), false);
        for (var id : reviewIds) {
            var review = Objects.requireNonNull(refs.get(id));
            var item = review.item();
            String itemKey = key(LineageKind.ITEM, item.id()), reviewKey = key(LineageKind.REVIEW, id);
            nodes.put(itemKey, new ReviewLineageNodeDTO(itemKey, LineageKind.ITEM, item, null, null, null, null));
            nodes.put(
                    reviewKey, new ReviewLineageNodeDTO(reviewKey, LineageKind.REVIEW, null, review, null, null, null));
            edges.add(new ReviewLineageEdgeDTO(itemKey, reviewKey, "REVIEWED_BY"));
            resultIds.addAll(lineage.findResultsOfReview(ws, id, LIMIT));
            lineage.findFeedbackIdsOfReview(ws, id).stream().limit(LIMIT).forEach(feedbackIds::add);
        }
        // The read has no order, so the graph lists the results in the order it reached them.
        var byId = results.findByWorkspaceIdAndIdIn(ws, resultIds).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var rows = resultIds.stream().map(byId::get).filter(Objects::nonNull).toList();
        var facts = rows.stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(ws, facts, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var severities = problemRecords.worstSeen(ws, resultIds);
        var seen = resultIds.isEmpty()
                ? Map.<UUID, List<Sighting>>of()
                : sightings.findSeen(ws, resultIds).stream().collect(Collectors.groupingBy(Sighting::getResultId));
        for (var v : views.operatorViews(ws, facts)) {
            var r = v.result();
            var resultKey = key(LineageKind.RESULT, r.id());
            nodes.put(
                    resultKey,
                    new ReviewLineageNodeDTO(
                            resultKey,
                            LineageKind.RESULT,
                            null,
                            null,
                            resultQuery.bound(v, permitted.contains(r.id()), severities.get(r.id())),
                            null,
                            null));
            edges.add(new ReviewLineageEdgeDTO(key(LineageKind.REVIEW, r.reviewId()), resultKey, "RECORDED"));
            for (var child :
                    seen.getOrDefault(r.id(), List.of()).stream().limit(LIMIT).toList()) {
                var childKey = key(LineageKind.PROBLEM, child.getProblemId());
                // Each result that saw the problem leads to the same node. It shows the words of the first one reached.
                nodes.putIfAbsent(
                        childKey,
                        new ReviewLineageNodeDTO(
                                childKey,
                                LineageKind.PROBLEM,
                                null,
                                null,
                                null,
                                new ProblemSummaryDTO(
                                        child.getProblemId(),
                                        Objects.requireNonNull(child.getSeverity()),
                                        permitted.contains(r.id())
                                                ? Objects.requireNonNullElse(
                                                        child.getStatement(), EvidenceVersion.CLEARED_SUMMARY)
                                                : "Evidence hidden"),
                                null));
                edges.add(new ReviewLineageEdgeDTO(resultKey, childKey, "RECORDS"));
            }
        }
        for (var f : lineage.findFeedback(ws, feedbackIds)) {
            var feedbackKey = key(LineageKind.FEEDBACK, f.getId());
            nodes.put(
                    feedbackKey,
                    new ReviewLineageNodeDTO(
                            feedbackKey,
                            LineageKind.FEEDBACK,
                            null,
                            null,
                            null,
                            null,
                            new ReviewBoundFeedbackDTO(
                                    f.getId(),
                                    FeedbackDestination.valueOf(f.getDestination()),
                                    FeedbackState.valueOf(f.getState()),
                                    f.getDeliveredAt(),
                                    f.getWithdrawn())));
        }
        if (!feedbackIds.isEmpty())
            lineage.findBindings(ws, feedbackIds).forEach(row -> {
                var feedbackKey = key(LineageKind.FEEDBACK, row.getFeedbackId());
                edges.add(new ReviewLineageEdgeDTO(key(LineageKind.RESULT, row.getResultId()), feedbackKey, "BASIS"));
                var boundProblemId = row.getProblemId();
                if (boundProblemId != null)
                    edges.add(new ReviewLineageEdgeDTO(key(LineageKind.PROBLEM, boundProblemId), feedbackKey, "BASIS"));
            });
        return new ReviewLineageDTO(
                key(kind, root),
                List.copyOf(nodes.values()),
                edges.stream()
                        .filter(e -> nodes.containsKey(e.from()) && nodes.containsKey(e.to()))
                        .distinct()
                        .toList());
    }

    private boolean staffLineage(Review review, long readerAccountId) {
        return switch (review.getAudience()) {
            case PERSONAL, BOARD -> false;
            case OPERATIONAL -> access.permitsInHistory(review, readerAccountId);
        };
    }

    private static String key(LineageKind kind, Object id) {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + id;
    }

    private static EntityNotFoundException missing(Object id) {
        return new EntityNotFoundException("Lineage", id.toString());
    }
}
