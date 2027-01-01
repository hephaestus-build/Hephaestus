package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.check.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.check.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.check.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.check.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.check.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.check.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.CheckView;
import de.tum.cit.aet.hephaestus.reviews.check.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.check.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.check.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.check.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.check.dto.ProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.check.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewCheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewCheckQueryService {
    private final CheckRepository checks;
    private final FindingRepository findings;
    private final ProblemRecords problemRecords;
    private final EvidenceRepository evidence;
    private final CheckViewQuery views;
    private final CheckPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final CheckMarkService marks;
    private final ReviewCheckListRepository listRows;
    private final ReviewFeedbackCounts feedbackCounts;
    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewCheckDTO> list(long workspaceId, CheckQueryFilter filter, CheckSort sort, Pageable page) {
        var rows = checks.list(workspaceId, filter.forStaff(), sort, false, page);
        if (rows.isEmpty()) return new PageImpl<>(List.of(), page, rows.getTotalElements());
        return new PageImpl<>(
                rows(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW),
                page,
                rows.getTotalElements());
    }

    /**
     * The checks of a board review, in the given order, for a reader who opened that board (ADR 0167 decision 3). The
     * caller checked the reader; the sources are checked here as for delivered feedback.
     */
    public List<ReviewCheckDTO> boardChecks(long workspaceId, List<ReviewCheck> ofReview) {
        return ofReview.isEmpty()
                ? List.of()
                : rows(workspaceId, ofReview, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    /** Which of {@code checkIds} the sources let a reader of the board see, as {@link #boardChecks} shows them. */
    public Set<UUID> readableOnBoard(long workspaceId, Set<UUID> checkIds) {
        if (checkIds.isEmpty()) return Set.of();
        var found = checks.findByWorkspaceIdAndIdIn(workspaceId, checkIds);
        var origins = reviews.findByWorkspaceIdAndIdIn(
                workspaceId, found.stream().map(ReviewCheck::getReviewId).collect(Collectors.toSet()));
        var unavailable = availability.unavailable(workspaceId, origins);
        var available = origins.stream()
                .filter(review -> review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION
                        && !unavailable.contains(review.getId()))
                .map(review -> review.getId())
                .collect(Collectors.toSet());
        return authorization.permitsAll(
                workspaceId,
                found.stream()
                        .filter(check -> available.contains(check.getReviewId()))
                        .map(ReviewCheck::facts)
                        .toList(),
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    private List<ReviewCheckDTO> rows(long workspaceId, List<ReviewCheck> content, SourceUsePurpose purpose) {
        var facts = content.stream().map(ReviewCheck::facts).toList();
        var permitted = authorization.permitsAll(workspaceId, facts, purpose);
        var ids = content.stream().map(ReviewCheck::getId).toList();
        var marked = listRows.markTimes(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(
                        ReviewCheckListRepository.MarkTime::checkId,
                        Collectors.toMap(
                                ReviewCheckListRepository.MarkTime::kind,
                                ReviewCheckListRepository.MarkTime::createdAt)));
        var counts = listRows.problemCounts(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        ReviewCheckListRepository.ProblemCount::checkId,
                        ReviewCheckListRepository.ProblemCount::count));
        var permittedIds = ids.stream().filter(permitted::contains).toList();
        var summaries = permittedIds.isEmpty()
                ? Map.<UUID, List<ProblemSummaryDTO>>of()
                : listRows.problemSummaries(workspaceId, permittedIds).stream()
                        .collect(Collectors.groupingBy(
                                ReviewCheckListRepository.ProblemSummary::checkId,
                                Collectors.mapping(
                                        row -> new ProblemSummaryDTO(
                                                row.id(),
                                                row.severity(),
                                                Objects.requireNonNullElse(
                                                        row.statement(), "Erased text")),
                                        Collectors.toList())));
        var feedback = feedbackCounts.byCheck(workspaceId, ids);
        var severities = problemRecords.worstSeen(workspaceId, ids);
        var notRead = presentation.notRead(
                workspaceId,
                content.stream()
                        .filter(check -> permitted.contains(check.getId()))
                        .toList());
        return views.operatorViews(workspaceId, facts).stream()
                .map(v -> {
                    var r = v.check();
                    var activeMarks = marked.getOrDefault(r.id(), Map.of());
                    var freshness = presentation.freshness(v);
                    boolean withheld = !permitted.contains(r.id());
                    return new ReviewCheckDTO(
                            r.id(),
                            r.reviewId(),
                            v.item(),
                            v.practice().slug(),
                            presentation.name(v),
                            r.outcome(),
                            severities.get(r.id()),
                            withheld ? null : r.summary(),
                            withheld,
                            v.review().getOrigin(),
                            r.recordedAt(),
                            freshness.currentness(),
                            freshness.unverifiableReason(),
                            freshness.capturedAt(),
                            activeMarks.get(CheckMarkKind.INCORRECT),
                            activeMarks.get(CheckMarkKind.ACCEPTED),
                            summaries.getOrDefault(r.id(), List.of()),
                            notRead.get(r.id()),
                            Math.toIntExact(counts.getOrDefault(r.id(), 0L)),
                            ReviewFeedbackCountsDTO.from(feedback.get(r.id())));
                })
                .toList();
    }

    /**
     * The elements that the quotes of each of {@code readable} and of its problems name, in the order of the quotes,
     * keyed by check id. A check that names none is absent. The caller found the checks and their sources readable.
     */
    public Map<UUID, List<String>> citedElements(long workspaceId, List<ReviewCheck> readable) {
        Map<UUID, List<String>> byCheck = new HashMap<>();
        if (readable.isEmpty()) return byCheck;
        // A problem's quotes name elements too, and the permit above read their sources as it read the check's.
        var quotes = evidence
                .findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(
                        workspaceId, readable.stream().map(ReviewCheck::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(Evidence::getCheckId));
        for (var check : readable) {
            var elements = quotes.getOrDefault(check.getId(), List.of()).stream()
                    .map(quote -> citedElement(quote, check.getRevision()))
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!elements.isEmpty()) byCheck.put(check.getId(), elements);
        }
        return byCheck;
    }

    /**
     * The element that the quote names in the revision that the check is about, or null where it names none. A quote
     * whose text ended names none.
     */
    private static @Nullable String citedElement(Evidence quote, @Nullable String revision) {
        var element = quote.getPartNativeId();
        if (quote.getQuote() == null || quote.getPartScope() == null || element == null || element.isBlank())
            return null;
        return quote.getRevision() != null && quote.getRevision().equals(revision) ? element : null;
    }

    /** @param access of {@link ReviewCheckDetails}, which each reader uses */
    public ReviewCheckDetailDTO get(long ws, UUID id, QuoteAccess access) {
        var r = checks.findForStaff(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("ReviewCheck", id.toString()));
        var v = views.operatorViews(ws, List.of(r.facts())).getFirst();
        boolean permitted = authorization.permits(ws, r, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var freshness = presentation.freshness(v);
        return new ReviewCheckDetailDTO(
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().slug(),
                presentation.name(v),
                r.getOutcome(),
                severity(ws, r.getId()),
                permitted ? r.getSummary() : null,
                v.review().getOrigin(),
                r.getRecordedAt(),
                freshness.currentness(),
                freshness.unverifiableReason(),
                freshness.capturedAt(),
                presentation.markedAt(r, CheckMarkKind.INCORRECT),
                presentation.markedAt(r, CheckMarkKind.ACCEPTED),
                r.getPracticeVersionId() == null
                        ? null
                        : r.getPracticeVersionId().toString(),
                v.version() == null ? null : v.version().number(),
                r.getRevision(),
                permitted ? r.getExplanation() : null,
                presentation.evidence(r, permitted, access),
                permitted ? presentation.notRead(ws, List.of(r)).get(r.getId()) : null,
                presentation.problems(r).stream()
                        .map(p -> presentation.problem(p, permitted, access))
                        .toList(),
                presentation.example(r, permitted, access),
                presentation.facts(r, permitted),
                !permitted,
                marks.listOfReadableCheck(ws, id).stream()
                        .map(m -> presentation.mark(ws, m))
                        .toList(),
                presentation.boundFeedback(r));
    }

    /** The marks on a check visible in Practice reviews. */
    public List<CheckMark> marks(long workspaceId, UUID checkId) {
        return marks.list(workspaceId, checkId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewProblemDTO> listProblems(
            long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child, Pageable page) {
        var rows = checks.problems(workspaceId, filter.forStaff(), child, page);
        var parents = parents(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var shown = presentation.problems(
                workspaceId,
                rows.getContent(),
                parents.values().stream()
                        .filter(Parent::permitted)
                        .map(parent -> parent.check().getId())
                        .collect(Collectors.toSet()),
                // A row shows the place of the first quote and no quote.
                QuoteAccess.CLOSED);
        return rows.map(p -> problemRow(
                Objects.requireNonNull(shown.get(new Finding.ForProblem(p.getCheckId(), p.requireProblemId()))),
                Objects.requireNonNull(parents.get(p.getCheckId()))));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long countChecks(long workspaceId, CheckQueryFilter filter) {
        return checks.countMatching(workspaceId, filter.forStaff(), false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long countProblems(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child) {
        return checks.countProblems(workspaceId, filter.forStaff(), child);
    }

    /**
     * A problem has one id in each check that saw it. The detail shows it as the last of those checks that Practice
     * reviews show saw it, by the order of the reviews.
     *
     * @param access of {@link ReviewCheckDetails}, which each reader uses
     */
    public ReviewProblemDetailDTO problem(long ws, UUID id, QuoteAccess access) {
        var seen = findings.findByWorkspaceIdAndProblemIdIn(ws, List.of(id)).stream()
                .collect(Collectors.toMap(Finding::getCheckId, Function.identity()));
        var shown = checks.findIdsForStaff(ws, seen.keySet().toArray(UUID[]::new));
        var saw = checks.findByWorkspaceIdAndIdIn(ws, shown);
        var orderedAt = reviews
                .findByWorkspaceIdAndIdIn(
                        ws, saw.stream().map(ReviewCheck::getReviewId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(Review::getId, Review::getOrderedAt));
        var p = saw.stream()
                .max(Comparator.comparing(check -> new ReviewOrder(
                        Objects.requireNonNull(orderedAt.get(check.getReviewId())),
                        check.getRecordedAt(),
                        check.getReviewId())))
                .map(newest -> Objects.requireNonNull(seen.get(newest.getId())))
                .orElseThrow(() -> new EntityNotFoundException("Problem", id.toString()));
        var parent = Objects.requireNonNull(parents(ws, List.of(p), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                .get(p.getCheckId()));
        var dto = presentation.problem(p, parent.permitted(), access);
        var row = problemRow(dto, parent);
        var v = parent.view();
        return new ReviewProblemDetailDTO(
                row.id(),
                row.checkId(),
                row.reviewId(),
                row.item(),
                row.practiceSlug(),
                row.practiceName(),
                row.group(),
                row.severity(),
                row.summary(),
                row.path(),
                row.startLine(),
                row.endLine(),
                row.side(),
                row.sourceKind(),
                row.evidenceHidden(),
                row.currentness(),
                row.unverifiableReason(),
                row.capturedAt(),
                row.markedIncorrectAt(),
                row.acceptedAt(),
                row.recordedAt(),
                dto,
                bound(v, !row.evidenceHidden(), severity(ws, row.checkId())));
    }

    /** The severity of a check: that of the worst problem that it saw. */
    private @Nullable Severity severity(long ws, UUID checkId) {
        return problemRecords.worstSeen(ws, List.of(checkId)).get(checkId);
    }

    /** @param severity the check's severity, as {@link ProblemRecords#worstSeen} gives it */
    public ReviewBoundCheckDTO bound(CheckView v, boolean permitted, @Nullable Severity severity) {
        var r = v.check();
        var freshness = presentation.freshness(v);
        return new ReviewBoundCheckDTO(
                r.id(),
                r.reviewId(),
                v.practice().slug(),
                presentation.name(v),
                r.outcome(),
                severity,
                permitted ? r.summary() : null,
                v.item(),
                r.recordedAt(),
                freshness.currentness(),
                freshness.unverifiableReason(),
                freshness.capturedAt());
    }

    /** What a problem row shows of its check, read once for every problem of the page that shares the check. */
    private record Parent(ReviewCheck check, CheckView view, boolean permitted, Map<CheckMarkKind, Instant> marks) {}

    /**
     * The checks of {@code rows}, each with its view, its evidence permission, and its active marks, read for all of them at once and keyed by check id.
     */
    private Map<UUID, Parent> parents(long ws, List<Finding> rows, SourceUsePurpose purpose) {
        if (rows.isEmpty()) return Map.of();
        var ids = rows.stream().map(Finding::getCheckId).distinct().toList();
        var byId = checks.findByWorkspaceIdAndIdIn(ws, ids).stream()
                .collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
        var loaded = ids.stream()
                .map(id -> Objects.requireNonNull(
                        byId.get(id), () -> "ReviewCheck " + id + " of a problem is not in the workspace"))
                .toList();
        var facts = loaded.stream().map(ReviewCheck::facts).toList();
        var permitted = authorization.permitsAll(ws, facts, purpose);
        var viewById = views.operatorViews(ws, facts).stream()
                .collect(Collectors.toMap(v -> v.check().id(), Function.identity()));
        Map<UUID, Map<CheckMarkKind, Instant>> marked = new HashMap<>();
        listRows.markTimes(ws, ids)
                .forEach(mark -> marked.computeIfAbsent(mark.checkId(), ignored -> new EnumMap<>(CheckMarkKind.class))
                        .merge(mark.kind(), mark.createdAt(), (left, right) -> left.isAfter(right) ? left : right));
        Map<UUID, Parent> parents = new HashMap<>();
        for (var r : loaded) {
            parents.put(
                    r.getId(),
                    new Parent(
                            r,
                            Objects.requireNonNull(viewById.get(r.getId())),
                            permitted.contains(r.getId()),
                            marked.getOrDefault(r.getId(), Map.of())));
        }
        return parents;
    }

    private ReviewProblemDTO problemRow(ProblemDTO dto, Parent parent) {
        var r = parent.check();
        var v = parent.view();
        boolean permitted = parent.permitted();
        var primary = dto.citations().isEmpty() ? null : dto.citations().getFirst();
        var group = v.practice().group();
        var freshness = presentation.freshness(v);
        return new ReviewProblemDTO(
                dto.id(),
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().slug(),
                presentation.name(v),
                group == null ? null : new GroupRefDTO(group.slug(), group.name(), group.icon(), group.color()),
                dto.severity(),
                dto.summary(),
                primary == null ? null : primary.path(),
                primary == null ? null : primary.startLine(),
                primary == null ? null : primary.endLine(),
                primary == null ? null : primary.side(),
                primary == null ? null : primary.sourceKind(),
                !permitted,
                freshness.currentness(),
                freshness.unverifiableReason(),
                freshness.capturedAt(),
                parent.marks().get(CheckMarkKind.INCORRECT),
                parent.marks().get(CheckMarkKind.ACCEPTED),
                r.getRecordedAt());
    }
}
