package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReviewBoundCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "run-records", propagate = false)
public class ReviewLineageService {
    private static final int LIMIT = 100;
    private final ReviewRepository reviews;
    private final WorkReadAccess access;
    private final CheckRepository checks;
    private final FindingRepository findings;
    private final ProblemRecords problemRecords;
    private final ReviewLineageRepository lineage;
    private final CheckCommunicationRepository communication;
    private final OwnerScope owners;
    private final ReviewSummaryQueryService reviewQuery;
    private final CheckViewQuery views;
    private final ReviewCheckQueryService checkQuery;
    private final ProductReferenceQuery references;
    private final EvidenceAuthorization authorization;

    @NamedInterface(name = "run-records", propagate = false)
    public record Result(ReviewBoundCheckDTO check, List<ProblemSummaryDTO> problems) {}

    @NamedInterface(name = "run-records", propagate = false)
    public record Basis(UUID checkId, UUID problemId, ReviewBoundFeedbackDTO feedback) {}

    @NamedInterface(name = "run-records", propagate = false)
    public record Records(
            String root,
            @Nullable ItemRefDTO item,
            List<ReviewRefDTO> reviews,
            List<Result> results,
            List<Basis> feedback) {}

    /** The lineage that {@code readerAccountId} may read. A trial that the reader may not read reads as unknown. */
    public Records read(long ws, ReviewLineageFilterParams filter, long readerAccountId) {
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
        ItemRefDTO work = null;
        var reviewIds = new LinkedHashSet<UUID>();
        var checkIds = new LinkedHashSet<UUID>();
        owners.keepWorkspaceJob(ws);
        // A board review reads as unknown (ADR 0167 decision 3).
        if (kind == LineageKind.ITEM) {
            var item = references
                    .items(ws, List.of(Objects.requireNonNull(itemId)))
                    .get(itemId);
            if (item == null) throw missing(root);
            work = item;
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
            checkIds.add(communication.checkOf(ws, id).orElseThrow(() -> missing(id)));
        }
        for (var id : List.copyOf(checkIds)) {
            var check = checks.findForStaff(id, ws).orElseThrow(() -> missing(root));
            reviewIds.add(check.getReviewId());
        }
        var refs = reviewQuery.refs(
                ws, reviewIds.stream().map(id -> reviewQuery.require(ws, id)).toList(), false);
        for (var id : reviewIds) {
            checkIds.addAll(lineage.findChecksOfReview(ws, id, LIMIT));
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
        var results = new ArrayList<Result>();
        for (var v : views.operatorViews(ws, facts)) {
            var r = v.check();
            var problems = seen.getOrDefault(r.id(), List.of()).stream()
                    .limit(LIMIT)
                    .map(child -> new ProblemSummaryDTO(
                            child.requireProblemId(),
                            Objects.requireNonNull(child.getSeverity()),
                            permitted.contains(r.id())
                                    ? Objects.requireNonNullElse(child.getStatement(), "Erased text")
                                    : "Evidence hidden"))
                    .toList();
            results.add(new Result(checkQuery.bound(v, permitted.contains(r.id()), severities.get(r.id())), problems));
        }
        var feedback = new ArrayList<Basis>();
        if (!checkIds.isEmpty()) {
            for (var f : communication.boundFeedback(ws, checkIds)) {
                feedback.add(new Basis(
                        f.getCheckId(),
                        f.getProblemId(),
                        new ReviewBoundFeedbackDTO(
                                f.getId(),
                                FeedbackDestination.ON_WORK,
                                FeedbackState.DELIVERED,
                                f.getDeliveredAt(),
                                f.getWithdrawn())));
            }
        }
        return new Records(
                root.toString(),
                work,
                reviewIds.stream()
                        .map(id -> Objects.requireNonNull(refs.get(id)))
                        .toList(),
                List.copyOf(results),
                List.copyOf(feedback));
    }

    private boolean staffLineage(Review review, long readerAccountId) {
        return switch (review.getAudience()) {
            case PERSONAL, BOARD -> false;
            case OPERATIONAL -> access.permitsInHistory(review, readerAccountId);
        };
    }

    private static EntityNotFoundException missing(Object id) {
        return new EntityNotFoundException("Lineage", id.toString());
    }
}
