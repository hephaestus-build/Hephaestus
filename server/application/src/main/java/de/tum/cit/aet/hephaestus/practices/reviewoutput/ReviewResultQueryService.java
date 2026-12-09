package de.tum.cit.aet.hephaestus.practices.reviewoutput;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.FlagCorrections;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.practices.model.Problem;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.model.ResultMark;
import de.tum.cit.aet.hephaestus.practices.result.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.practices.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.practices.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.practices.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultView;
import de.tum.cit.aet.hephaestus.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.practices.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.practices.review.TeamContentReader;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewAnchorDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDetailDTO;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.practices.spi.ResultSort;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewResultQueryService {
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final EvidenceAuthorization authorization;
    private final ResultMarkService marks;
    private final ReviewResultListRepository listRows;
    private final TeamContentReader teamContent;
    private final SubmittedSnapshots snapshots;
    private final SubmittedVersions versions;
    private final FlagCorrections flags;

    /** The filter, count and timestamps share a snapshot if a reader loses access during the list read. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<ReviewResultDTO> list(long workspaceId, ResultQueryFilter filter, ResultSort sort, Pageable page) {
        var content = teamContent.read(workspaceId);
        var rows = results.list(workspaceId, filter.readableBy(content), sort, false, page);
        if (rows.isEmpty()) return new PageImpl<>(List.of(), page, rows.getTotalElements());
        return new PageImpl<>(
                rows(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW, false, content),
                page,
                rows.getTotalElements());
    }

    /**
     * The observations of a team review that the reader may read, in the given order (ADR 0167 decision 3). The
     * caller asked the content audience guard for the review; the sources are checked here as for delivered feedback.
     */
    public List<ReviewResultDTO> memberResults(long workspaceId, List<Result> readable) {
        return readable.isEmpty()
                ? List.of()
                : rows(workspaceId, readable, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, true, TeamContent.NONE);
    }

    /** The problems among {@code problemIds} of observations that the caller found readable, keyed by id. */
    public Map<UUID, ReviewProblemDTO> memberProblems(long ws, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        var rows = problems.findByWorkspaceIdAndIdIn(ws, problemIds);
        var parents = parents(ws, rows, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        return rows.stream()
                .collect(Collectors.toMap(
                        Problem::getId,
                        problem ->
                                problemRow(problem, Objects.requireNonNull(parents.get(problem.getResultId())), null)));
    }

    /**
     * The rows of {@code content}. The member routes show counts for the feedback states that a developer can see.
     */
    private List<ReviewResultDTO> rows(
            long workspaceId, List<Result> content, SourceUsePurpose purpose, boolean member, TeamContent visibility) {
        var facts = content.stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(workspaceId, facts, purpose);
        var anchors = anchors(workspaceId, content, permitted);
        var ids = content.stream().map(Result::getId).toList();
        Map<UUID, Instant> flagged = new HashMap<>();
        if (!member) {
            latestFlags(workspaceId, ids)
                    .forEach((scope, time) -> flagged.merge(scope.resultId(), time, ReviewResultQueryService::later));
        }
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
                                        row -> new ProblemSummaryDTO(row.id(), row.severity(), row.summary()),
                                        Collectors.toList())));
        var feedback = listRows.feedbackCounts(workspaceId, ids, visibility.endedReviewsParameter()).stream()
                .collect(Collectors.groupingBy(ReviewResultListRepository.FeedbackCount::getResultId));
        return views.operatorViews(workspaceId, facts).stream()
                .map(v -> {
                    var r = v.result();
                    var activeMarks = marked.getOrDefault(r.id(), Map.of());
                    var freshness = presentation.freshness(v);
                    return new ReviewResultDTO(
                            r.id(),
                            r.reviewId(),
                            v.item(),
                            v.practice().getSlug(),
                            presentation.name(v),
                            r.outcome(),
                            r.severity(),
                            permitted.contains(r.id()) ? r.summary() : null,
                            v.review().getOrigin(),
                            r.recordedAt(),
                            freshness.currentness(),
                            freshness.unverifiableReason(),
                            freshness.capturedAt(),
                            activeMarks.get(ResultMarkKind.INCORRECT),
                            activeMarks.get(ResultMarkKind.ACCEPTED),
                            flagged.get(r.id()),
                            summaries.getOrDefault(r.id(), List.of()),
                            anchors.getOrDefault(r.id(), List.of()),
                            Math.toIntExact(counts.getOrDefault(r.id(), 0L)),
                            feedbackCounts(feedback.getOrDefault(r.id(), List.of()), member));
                })
                .toList();
    }

    private Map<UUID, List<ReviewAnchorDTO>> anchors(long workspaceId, List<Result> content, Set<UUID> permitted) {
        Map<UUID, List<CitedElement>> byResult = new HashMap<>();
        Set<SubmittedSnapshots.SnapshotRef> refs = new HashSet<>();
        var readable =
                content.stream().map(Result::getId).filter(permitted::contains).toList();
        // A problem's citations name elements too, and the permit above read their sources as it read the result's.
        Map<UUID, List<JsonNode>> problemCitations = new HashMap<>();
        if (!readable.isEmpty())
            for (var row : problems.findCitations(workspaceId, readable))
                row.citations()
                        .forEach(citation -> problemCitations
                                .computeIfAbsent(row.resultId(), id -> new ArrayList<>())
                                .add(citation));
        for (var result : content) {
            if (!permitted.contains(result.getId())) continue;
            var elements = Stream.concat(
                            result.citations().stream(),
                            problemCitations.getOrDefault(result.getId(), List.of()).stream())
                    .map(citation -> citedElement(citation.path("anchor"), result.getItemVersion()))
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (elements.isEmpty()) continue;
            byResult.put(result.getId(), elements);
            elements.forEach(element -> refs.add(element.snapshot()));
        }
        if (refs.isEmpty()) return Map.of();

        var snapshotIds = snapshots.ids(workspaceId, refs);
        var versionIds =
                refs.stream().map(SubmittedSnapshots.SnapshotRef::versionId).collect(Collectors.toSet());
        var numbers = versions.numbers(
                workspaceId,
                versions.itemsOf(workspaceId, versionIds).entrySet().stream()
                        .map(item -> new SubmittedVersions.Ref(item.getValue(), item.getKey()))
                        .toList());
        var numberOf = numbers.entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().versionId(), Map.Entry::getValue));
        var elements = byResult.values().stream()
                .flatMap(List::stream)
                .map(element -> {
                    var id = snapshotIds.get(element.snapshot());
                    return id == null ? null : new SubmittedSnapshots.ElementRef(id, element.elementId());
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var labels = snapshots.labels(workspaceId, elements);
        return byResult.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        row -> row.getValue().stream()
                                .map(element -> {
                                    var versionId = element.snapshot().versionId();
                                    var number = numberOf.get(versionId);
                                    if (number == null) return null;
                                    // A gone element stays an anchor, with no snapshot and no label.
                                    var id = snapshotIds.get(element.snapshot());
                                    return new ReviewAnchorDTO(
                                            versionId,
                                            id,
                                            element.elementId(),
                                            id == null
                                                    ? null
                                                    : labels.get(
                                                            new SubmittedSnapshots.ElementRef(id, element.elementId())),
                                            number);
                                })
                                .filter(Objects::nonNull)
                                .distinct()
                                .toList()));
    }

    private static @Nullable CitedElement citedElement(JsonNode anchor, @Nullable String itemVersion) {
        var version = anchor.path("versionId");
        var key = anchor.path("snapshotKey");
        var element = anchor.path("elementId");
        if (!version.isString() || !key.isString() || !element.isString()) return null;
        var versionId = version.asString();
        if (!versionId.equals(itemVersion)
                || key.asString().isBlank()
                || element.asString().isBlank()) return null;
        try {
            var id = UUID.fromString(versionId);
            return id.toString().equals(versionId)
                    ? new CitedElement(new SubmittedSnapshots.SnapshotRef(id, key.asString()), element.asString())
                    : null;
        } catch (IllegalArgumentException notAVersionId) {
            return null;
        }
    }

    private record CitedElement(SubmittedSnapshots.SnapshotRef snapshot, String elementId) {}

    private static ReviewFeedbackCountsDTO feedbackCounts(
            List<ReviewResultListRepository.FeedbackCount> rows, boolean member) {
        var counts = new EnumMap<FeedbackState, Integer>(FeedbackState.class);
        rows.stream()
                .filter(row -> !member || FeedbackState.VISIBLE_TO_DEVELOPER.contains(row.getState()))
                .forEach(row -> counts.put(row.getState(), Math.toIntExact(row.getCount())));
        return ReviewFeedbackCountsDTO.from(counts);
    }

    public ReviewResultDetailDTO get(long ws, UUID id) {
        var content = teamContent.read(ws);
        var r = content.require(ended -> results.findReadable(id, ws, content.teamsParameter(), ended), "Result", id);
        var v = views.operatorViews(ws, List.of(r.facts())).getFirst();
        boolean permitted = authorization.permits(ws, r, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var freshness = presentation.freshness(v);
        return new ReviewResultDetailDTO(
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().getSlug(),
                presentation.name(v),
                r.getOutcome(),
                r.getSeverity(),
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
                v.version() == null ? null : v.version().getNumber(),
                r.getItemVersion(),
                permitted ? r.getExplanation() : null,
                presentation.evidence(r, permitted),
                presentation.problems(r).stream()
                        .map(p -> presentation.problem(p, permitted))
                        .toList(),
                presentation.example(r, permitted),
                presentation.coverage(r, permitted),
                r.getEndedAt(),
                r.getEndReason(),
                r.getEvidenceVersion(),
                !permitted,
                marks.listOfReadableResult(ws, id).stream()
                        .map(m -> presentation.mark(ws, m))
                        .toList(),
                presentation.boundFeedback(r, content),
                SecurityUtils.getCurrentAccountId()
                        .map(reader -> flags.flags(ws, reader, id))
                        .orElseGet(List::of));
    }

    /** The marks of a result that the reader may read: a team review's result for a reader of its team. */
    public List<ResultMark> marks(long workspaceId, UUID resultId) {
        return marks.list(workspaceId, resultId, teamContent.read(workspaceId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<ReviewProblemDTO> listProblems(
            long workspaceId, ResultQueryFilter filter, ProblemQueryFilter child, Pageable page) {
        var content = teamContent.read(workspaceId);
        var rows = results.problems(workspaceId, filter.readableBy(content), child, page);
        var parents = parents(workspaceId, rows.getContent(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        var flagged = latestFlags(workspaceId, parents.keySet());
        return rows.map(
                p -> problemRow(p, Objects.requireNonNull(parents.get(p.getResultId())), problemFlaggedAt(p, flagged)));
    }

    public long countResults(long workspaceId, ResultQueryFilter filter) {
        return results.countMatching(workspaceId, readableFilter(workspaceId, filter), false);
    }

    public long countProblems(long workspaceId, ResultQueryFilter filter, ProblemQueryFilter child) {
        return results.countProblems(workspaceId, readableFilter(workspaceId, filter), child);
    }

    private ResultQueryFilter readableFilter(long workspaceId, ResultQueryFilter filter) {
        return filter.readableBy(teamContent.read(workspaceId));
    }

    public ReviewProblemDetailDTO problem(long ws, UUID id) {
        var p = problems.findByIdAndWorkspaceId(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("Problem", id.toString()));
        var content = teamContent.read(ws);
        content.require(
                ended -> results.findReadable(p.getResultId(), ws, content.teamsParameter(), ended), "Problem", id);
        var parent = Objects.requireNonNull(parents(ws, List.of(p), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)
                .get(p.getResultId()));
        var row = problemRow(p, parent, problemFlaggedAt(p, latestFlags(ws, List.of(p.getResultId()))));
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
                row.flaggedAt(),
                row.recordedAt(),
                presentation.problem(p, !row.evidenceHidden()),
                bound(v, !row.evidenceHidden()));
    }

    public ReviewBoundResultDTO bound(ResultView v, boolean permitted) {
        var r = v.result();
        var freshness = presentation.freshness(v);
        return new ReviewBoundResultDTO(
                r.id(),
                r.reviewId(),
                v.practice().getSlug(),
                presentation.name(v),
                r.outcome(),
                r.severity(),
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
    private Map<UUID, Parent> parents(long ws, List<Problem> rows, SourceUsePurpose purpose) {
        if (rows.isEmpty()) return Map.of();
        var ids = rows.stream().map(Problem::getResultId).distinct().toList();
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

    private Map<FlagCorrections.CorrectionScope, Instant> latestFlags(long ws, Collection<UUID> resultIds) {
        return SecurityUtils.getCurrentAccountId()
                .map(reader -> flags.latest(ws, reader, resultIds))
                .orElseGet(Map::of);
    }

    private static @Nullable Instant problemFlaggedAt(
            Problem problem, Map<FlagCorrections.CorrectionScope, Instant> latest) {
        var whole = latest.get(new FlagCorrections.CorrectionScope(problem.getResultId(), null));
        var part = latest.get(new FlagCorrections.CorrectionScope(problem.getResultId(), problem.getId()));
        if (whole == null) return part;
        if (part == null) return whole;
        return later(whole, part);
    }

    private static Instant later(Instant left, Instant right) {
        return left.isAfter(right) ? left : right;
    }

    private ReviewProblemDTO problemRow(Problem p, Parent parent, @Nullable Instant flaggedAt) {
        var r = parent.result();
        var v = parent.view();
        boolean permitted = parent.permitted();
        var dto = presentation.problem(p, permitted);
        var primary = dto.citations().isEmpty() ? null : dto.citations().getFirst();
        var group = v.practice().getGroup();
        var freshness = presentation.freshness(v);
        return new ReviewProblemDTO(
                p.getId(),
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().getSlug(),
                presentation.name(v),
                group == null
                        ? null
                        : new GroupRefDTO(group.getSlug(), group.getName(), group.getIcon(), group.getColor()),
                p.getSeverity(),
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
                flaggedAt,
                r.getRecordedAt());
    }
}
