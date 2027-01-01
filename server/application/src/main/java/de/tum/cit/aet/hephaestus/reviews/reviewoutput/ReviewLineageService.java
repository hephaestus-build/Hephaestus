package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.check.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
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
    private final CheckRepository checks;
    private final FindingRepository findings;
    private final ProblemRecords problemRecords;
    private final ReviewLineageRepository lineage;
    private final ReviewSummaryQueryService reviewQuery;
    private final CheckViewQuery views;
    private final ReviewCheckQueryService checkQuery;
    private final ProductReferenceQuery references;
    private final EvidenceAuthorization authorization;

    /** The lineage that {@code readerAccountId} may read. A trial that the reader may not read reads as unknown. */
    public ReviewLineageDTO graph(long ws, ReviewLineageFilterParams filter, long readerAccountId) {
        var kind = filter.kind();
        var itemId = filter.itemId();
        var reviewId = filter.reviewId();
        var checkId = filter.checkId();
        var problemId = filter.problemId();
        var feedbackId = filter.feedbackId();
        if (Stream.of(itemId, reviewId, checkId, problemId, feedbackId)
                        .filter(Objects::nonNull)
                        .count()
                != 1) throw new InvalidInputException("Select exactly one lineage record.");
        Object root = switch (kind) {
            case ITEM -> itemId;
            case REVIEW -> reviewId;
            case CHECK -> checkId;
            case PROBLEM -> problemId;
            case FEEDBACK -> feedbackId;
        };
        if (root == null) throw new InvalidInputException("The selected id must match the lineage kind.");
        var nodes = new LinkedHashMap<String, ReviewLineageNodeDTO>();
        var edges = new ArrayList<ReviewLineageEdgeDTO>();
        var reviewIds = new LinkedHashSet<UUID>();
        var checkIds = new LinkedHashSet<UUID>();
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
            // A trial writes no check, so only an item or a review id leads to one.
            if (!staffLineage(review, readerAccountId))
                throw new EntityNotFoundException("Review", reviewId.toString());
        }
        if (kind == LineageKind.PROBLEM) {
            // A problem has one id in each check that saw it, so it leads to each of them that Practice reviews show.
            var saw = findings.findByWorkspaceIdAndProblemIdIn(ws, List.of(Objects.requireNonNull(problemId))).stream()
                    .map(Finding::getCheckId)
                    .toArray(UUID[]::new);
            checks.findIdsForStaff(ws, saw).stream().limit(LIMIT).forEach(checkIds::add);
            if (checkIds.isEmpty()) throw missing(root);
        }
        if (kind == LineageKind.CHECK) checkIds.add(Objects.requireNonNull(checkId));
        if (kind == LineageKind.FEEDBACK) {
            var id = Objects.requireNonNull(feedbackId);
            feedbackIds.add(id);
            if (lineage.findFeedback(ws, feedbackIds).isEmpty()) throw missing(id);
            lineage.findBindings(ws, feedbackIds).forEach(row -> checkIds.add(row.getCheckId()));
        }
        for (var id : List.copyOf(checkIds)) {
            var check = checks.findForStaff(id, ws).orElseThrow(() -> missing(root));
            reviewIds.add(check.getReviewId());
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
            checkIds.addAll(lineage.findResultsOfReview(ws, id, LIMIT));
            lineage.findFeedbackIdsOfReview(ws, id).stream().limit(LIMIT).forEach(feedbackIds::add);
        }
        // The read has no order, so the graph lists the checks in the order it reached them.
        var byId = checks.findByWorkspaceIdAndIdIn(ws, checkIds).stream()
                .collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
        var rows = checkIds.stream().map(byId::get).filter(Objects::nonNull).toList();
        var facts = rows.stream().map(ReviewCheck::facts).toList();
        var permitted = authorization.permitsAll(ws, facts, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var severities = problemRecords.worstSeen(ws, checkIds);
        var seen = checkIds.isEmpty()
                ? Map.<UUID, List<Finding>>of()
                : findings.findSeen(ws, checkIds).stream().collect(Collectors.groupingBy(Finding::getCheckId));
        for (var v : views.operatorViews(ws, facts)) {
            var r = v.check();
            var checkKey = key(LineageKind.CHECK, r.id());
            nodes.put(
                    checkKey,
                    new ReviewLineageNodeDTO(
                            checkKey,
                            LineageKind.CHECK,
                            null,
                            null,
                            checkQuery.bound(v, permitted.contains(r.id()), severities.get(r.id())),
                            null,
                            null));
            edges.add(new ReviewLineageEdgeDTO(key(LineageKind.REVIEW, r.reviewId()), checkKey, "RECORDED"));
            for (var child :
                    seen.getOrDefault(r.id(), List.of()).stream().limit(LIMIT).toList()) {
                var childKey = key(LineageKind.PROBLEM, child.requireProblemId());
                // Each check that saw the problem leads to the same node. It shows the words of the first one reached.
                nodes.putIfAbsent(
                        childKey,
                        new ReviewLineageNodeDTO(
                                childKey,
                                LineageKind.PROBLEM,
                                null,
                                null,
                                null,
                                new ProblemSummaryDTO(
                                        child.requireProblemId(),
                                        Objects.requireNonNull(child.getSeverity()),
                                        permitted.contains(r.id())
                                                ? Objects.requireNonNullElse(
                                                        child.getStatement(), "Erased text")
                                                : "Evidence hidden"),
                                null));
                edges.add(new ReviewLineageEdgeDTO(checkKey, childKey, "RECORDS"));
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
                edges.add(new ReviewLineageEdgeDTO(key(LineageKind.CHECK, row.getCheckId()), feedbackKey, "BASIS"));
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
