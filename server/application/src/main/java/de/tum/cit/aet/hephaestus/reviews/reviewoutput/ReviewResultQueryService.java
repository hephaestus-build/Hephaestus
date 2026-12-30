package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultReaders;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewResultQueryService {
    private final ResultRepository results;
    private final ResultReaders readers;
    private final SightingRepository sightings;
    private final ProblemRecords problemRecords;
    private final EvidenceRepository evidence;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final ResultMarkService marks;
    private final ReviewResultListRepository listRows;
    private final ReviewFeedbackCounts feedbackCounts;
    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewResultDTO> list(long workspaceId, ResultQueryFilter filter, ResultSort sort, Pageable page) {
        var rows = results.list(workspaceId, filter.forStaff(), sort, false, page);
        if (rows.isEmpty()) return new PageImpl<>(List.of(), page, rows.getTotalElements());
        return new PageImpl<>(
                rows(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW),
                page,
                rows.getTotalElements());
    }

    /**
     * The results of a board review, in the given order, for a reader who opened that board (ADR 0167 decision 3). The
     * caller checked the reader; the sources are checked here as for delivered feedback.
     */
    public List<ReviewResultDTO> boardResults(long workspaceId, List<Result> ofReview) {
        return ofReview.isEmpty()
                ? List.of()
                : rows(workspaceId, ofReview, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    /** Which of {@code resultIds} the sources let a reader of the board see, as {@link #boardResults} shows them. */
    public Set<UUID> readableOnBoard(long workspaceId, Set<UUID> resultIds) {
        if (resultIds.isEmpty()) return Set.of();
        var found = results.findByWorkspaceIdAndIdIn(workspaceId, resultIds);
        var origins = reviews.findByWorkspaceIdAndIdIn(
                workspaceId, found.stream().map(Result::getReviewId).collect(Collectors.toSet()));
        var unavailable = availability.unavailable(workspaceId, origins);
        var available = origins.stream()
                .filter(review -> review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION
                        && !unavailable.contains(review.getId()))
                .map(review -> review.getId())
                .collect(Collectors.toSet());
        return authorization.permitsAll(
                workspaceId,
                found.stream()
                        .filter(result -> available.contains(result.getReviewId()))
                        .map(Result::facts)
                        .toList(),
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    private List<ReviewResultDTO> rows(long workspaceId, List<Result> content, SourceUsePurpose purpose) {
        var facts = content.stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(workspaceId, facts, purpose);
        var ids = content.stream().map(Result::getId).toList();
        var marked = listRows.markTimes(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(
                        ReviewResultListRepository.MarkTime::resultId,
                        Collectors.toMap(
                                ReviewResultListRepository.MarkTime::kind,
                                ReviewResultListRepository.MarkTime::createdAt)));
        var counts = listRows.problemCounts(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        ReviewResultListRepository.ProblemCount::resultId,
                        ReviewResultListRepository.ProblemCount::count));
        var permittedIds = ids.stream().filter(permitted::contains).toList();
        var summaries = permittedIds.isEmpty()
                ? Map.<UUID, List<ProblemSummaryDTO>>of()
                : listRows.problemSummaries(workspaceId, permittedIds).stream()
                        .collect(Collectors.groupingBy(
                                ReviewResultListRepository.ProblemSummary::resultId,
                                Collectors.mapping(
                                        row -> new ProblemSummaryDTO(
                                                row.id(),
                                                row.severity(),
                                                Objects.requireNonNullElse(
                                                        row.statement(), EvidenceVersion.CLEARED_SUMMARY)),
                                        Collectors.toList())));
        var feedback = feedbackCounts.byResult(workspaceId, ids);
        var severities = problemRecords.worstSeen(workspaceId, ids);
        var notRead = presentation.notRead(
                workspaceId,
                content.stream()
                        .filter(result -> permitted.contains(result.getId()))
                        .toList());
        return views.operatorViews(workspaceId, facts).stream()
                .map(v -> {
                    var r = v.result();
                    var activeMarks = marked.getOrDefault(r.id(), Map.of());
                    var freshness = presentation.freshness(v);
                    boolean withheld = !permitted.contains(r.id());
                    return new ReviewResultDTO(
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
                            activeMarks.get(ResultMarkKind.INCORRECT),
                            activeMarks.get(ResultMarkKind.ACCEPTED),
                            summaries.getOrDefault(r.id(), List.of()),
                            notRead.get(r.id()),
                            Math.toIntExact(counts.getOrDefault(r.id(), 0L)),
                            ReviewFeedbackCountsDTO.from(feedback.get(r.id())));
                })
                .toList();
    }

    /**
     * The elements that the quotes of each of {@code readable} and of its problems name, in the order of the quotes,
     * keyed by result id. A result that names none is absent. The caller found the results and their sources readable.
     */
    public Map<UUID, List<String>> citedElements(long workspaceId, List<Result> readable) {
        Map<UUID, List<String>> byResult = new HashMap<>();
        if (readable.isEmpty()) return byResult;
        // A problem's quotes name elements too, and the permit above read their sources as it read the result's.
        var quotes = evidence
                .findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(
                        workspaceId, readable.stream().map(Result::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(Evidence::getResultId));
        for (var result : readable) {
            var elements = quotes.getOrDefault(result.getId(), List.of()).stream()
                    .map(quote -> citedElement(quote, result.getRevision()))
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!elements.isEmpty()) byResult.put(result.getId(), elements);
        }
        return byResult;
    }

    /**
     * The element that the quote names in the revision that the result is about, or null where it names none. A quote
     * whose text ended names none.
     */
    private static @Nullable String citedElement(Evidence quote, @Nullable String revision) {
        var element = quote.getPartNativeId();
        if (quote.getQuote() == null || quote.getPartScope() == null || element == null || element.isBlank())
            return null;
        return quote.getRevision() != null && quote.getRevision().equals(revision) ? element : null;
    }

    /** One result for an admin: its quotes only from work that this admin may open in its tool now. */
    @Transactional(propagation = Propagation.NEVER)
    public ReviewResultDetailDTO get(long ws, UUID id, long readerAccountId) {
        return readers.withQuotes(ws, readerAccountId, access -> get(ws, id, access));
    }

    private ReviewResultDetailDTO get(long ws, UUID id, QuoteAccess access) {
        var r = results.findForStaff(id, ws).orElseThrow(() -> new EntityNotFoundException("Result", id.toString()));
        var v = views.operatorViews(ws, List.of(r.facts())).getFirst();
        boolean permitted = authorization.permits(ws, r, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var freshness = presentation.freshness(v);
        return new ReviewResultDetailDTO(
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
                presentation.markedAt(r, ResultMarkKind.INCORRECT),
                presentation.markedAt(r, ResultMarkKind.ACCEPTED),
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
                r.getEvidenceVersion(),
                !permitted,
                marks.listOfReadableResult(ws, id).stream()
                        .map(m -> presentation.mark(ws, m))
                        .toList(),
                presentation.boundFeedback(r));
    }

    /** The marks on a result visible in Practice reviews. */
    public List<ResultMark> marks(long workspaceId, UUID resultId) {
        return marks.list(workspaceId, resultId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewProblemDTO> listProblems(
            long workspaceId, ResultQueryFilter filter, ProblemQueryFilter child, Pageable page) {
        var rows = results.problems(workspaceId, filter.forStaff(), child, page);
        var parents = parents(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var shown = presentation.problems(
                workspaceId,
                rows.getContent(),
                parents.values().stream()
                        .filter(Parent::permitted)
                        .map(parent -> parent.result().getId())
                        .collect(Collectors.toSet()),
                // A row shows the place of the first quote and no quote.
                QuoteAccess.CLOSED);
        return rows.map(p -> problemRow(
                Objects.requireNonNull(shown.get(new Sighting.Key(p.getResultId(), p.getProblemId()))),
                Objects.requireNonNull(parents.get(p.getResultId()))));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long countResults(long workspaceId, ResultQueryFilter filter) {
        return results.countMatching(workspaceId, filter.forStaff(), false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long countProblems(long workspaceId, ResultQueryFilter filter, ProblemQueryFilter child) {
        return results.countProblems(workspaceId, filter.forStaff(), child);
    }

    /**
     * A problem has one id in each result that saw it. The detail shows it as the last of those results that Practice
     * reviews show saw it, by the order of the reviews. Its quotes are only from work that this admin may open in its tool now.
     */
    @Transactional(propagation = Propagation.NEVER)
    public ReviewProblemDetailDTO problem(long ws, UUID id, long readerAccountId) {
        return readers.withQuotes(ws, readerAccountId, access -> problem(ws, id, access));
    }

    private ReviewProblemDetailDTO problem(long ws, UUID id, QuoteAccess access) {
        var seen = sightings.findByWorkspaceIdAndProblemIdIn(ws, List.of(id)).stream()
                .filter(Sighting::isSeen)
                .collect(Collectors.toMap(Sighting::getResultId, Function.identity()));
        var shown = results.findIdsForStaff(ws, seen.keySet().toArray(UUID[]::new));
        var saw = results.findByWorkspaceIdAndIdIn(ws, shown);
        var orderedAt = reviews
                .findByWorkspaceIdAndIdIn(
                        ws, saw.stream().map(Result::getReviewId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(Review::getId, Review::getOrderedAt));
        var p = saw.stream()
                .max(Comparator.comparing(result -> new ReviewOrder(
                        Objects.requireNonNull(orderedAt.get(result.getReviewId())),
                        result.getRecordedAt(),
                        result.getReviewId())))
                .map(newest -> Objects.requireNonNull(seen.get(newest.getId())))
                .orElseThrow(() -> new EntityNotFoundException("Problem", id.toString()));
        var parent = Objects.requireNonNull(parents(ws, List.of(p), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                .get(p.getResultId()));
        var dto = presentation.problem(p, parent.permitted(), access);
        var row = problemRow(dto, parent);
        var v = parent.view();
        return new ReviewProblemDetailDTO(
                row.id(),
                row.resultId(),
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
                bound(v, !row.evidenceHidden(), severity(ws, row.resultId())));
    }

    /** The severity of a result: that of the worst problem that it saw. */
    private @Nullable Severity severity(long ws, UUID resultId) {
        return problemRecords.worstSeen(ws, List.of(resultId)).get(resultId);
    }

    /** @param severity the result's severity, as {@link ProblemRecords#worstSeen} gives it */
    public ReviewBoundResultDTO bound(ResultView v, boolean permitted, @Nullable Severity severity) {
        var r = v.result();
        var freshness = presentation.freshness(v);
        return new ReviewBoundResultDTO(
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

    /** What a problem row shows of its result, read once for every problem of the page that shares the result. */
    private record Parent(Result result, ResultView view, boolean permitted, Map<ResultMarkKind, Instant> marks) {}

    /**
     * The results of {@code rows}, each with its view, its evidence permission, and its active marks, read for all of them at once and keyed by result id.
     */
    private Map<UUID, Parent> parents(long ws, List<Sighting> rows, SourceUsePurpose purpose) {
        if (rows.isEmpty()) return Map.of();
        var ids = rows.stream().map(Sighting::getResultId).distinct().toList();
        var byId = results.findByWorkspaceIdAndIdIn(ws, ids).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var loaded = ids.stream()
                .map(id -> Objects.requireNonNull(
                        byId.get(id), () -> "Result " + id + " of a problem is not in the workspace"))
                .toList();
        var facts = loaded.stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(ws, facts, purpose);
        var viewById = views.operatorViews(ws, facts).stream()
                .collect(Collectors.toMap(v -> v.result().id(), Function.identity()));
        Map<UUID, Map<ResultMarkKind, Instant>> marked = new HashMap<>();
        listRows.markTimes(ws, ids)
                .forEach(mark -> marked.computeIfAbsent(mark.resultId(), ignored -> new EnumMap<>(ResultMarkKind.class))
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
        var r = parent.result();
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
                parent.marks().get(ResultMarkKind.INCORRECT),
                parent.marks().get(ResultMarkKind.ACCEPTED),
                r.getRecordedAt());
    }
}
