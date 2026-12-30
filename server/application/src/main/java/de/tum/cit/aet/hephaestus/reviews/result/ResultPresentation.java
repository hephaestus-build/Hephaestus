package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceSources;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultExampleDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ResultMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ClaimBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultPresentation {
    private final ResultMarkRepository marks;
    private final ProblemRepository problems;
    private final ProductReferenceQuery references;
    private final ResultCommunicationRepository communication;
    private final ResultFeedback feedback;
    private final NotReadLines notRead;
    private final JsonMapper json;

    /** What Hephaestus did not read for each of {@code readable}, by result id; absent when it left nothing out. */
    public Map<UUID, String> notRead(long workspaceId, Collection<Result> readable) {
        return notRead.of(workspaceId, readable);
    }

    public String name(ResultView view) {
        return view.version() == null || view.version().name() == null
                ? "Unknown practice version"
                : Objects.requireNonNull(view.version().name());
    }

    public Currentness currentness(ResultView view) {
        return freshness(view).currentness();
    }

    public Freshness freshness(ResultView view) {
        return ResultVisibilityPolicy.freshness(
                view.result(), view.version(), view.practice().current(), view.sourceFreshness());
    }

    public @Nullable Instant markedAt(Result result, ResultMarkKind kind) {
        return marks
                .findByWorkspaceIdAndResultIdOrderByCreatedAtDescIdDesc(result.getWorkspaceId(), result.getId())
                .stream()
                .filter(m -> m.getKind() == kind && m.getRemovedAt() == null)
                .map(ResultMark::getCreatedAt)
                .findFirst()
                .orElse(null);
    }

    public List<Problem> problems(Result result) {
        return problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(result.getWorkspaceId(), result.getId());
    }

    public ProblemDTO problem(Problem child, boolean permitted) {
        return new ProblemDTO(
                child.getId(),
                child.getSeverity(),
                permitted ? child.getSummary() : "Evidence hidden",
                child.getResultId(),
                child.getPosition(),
                permitted ? child.getKey() : null,
                permitted ? child.getExplanation() : null,
                permitted
                        ? named(json.convertValue(
                                child.getCitations(), new TypeReference<List<EvidenceCitationDTO>>() {}))
                        : List.of(),
                permitted && child.getBasis() != null ? json.convertValue(child.getBasis(), ClaimBasis.class) : null,
                permitted ? child.getNextStep() : null);
    }

    public List<ResultListDTO> lists(long workspaceId, Collection<ResultView> views, Set<UUID> permitted) {
        if (views.isEmpty()) return List.of();
        var ids = views.stream().map(v -> v.result().id()).toList();
        var marked = marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(ResultMark::getResultId));
        var children = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(Problem::getResultId));
        return views.stream()
                .map(v -> list(
                        v,
                        permitted.contains(v.result().id()),
                        marked.getOrDefault(v.result().id(), List.of()),
                        children.getOrDefault(v.result().id(), List.of())))
                .toList();
    }

    private ResultListDTO list(ResultView v, boolean permitted, List<ResultMark> activeMarks, List<Problem> children) {
        var r = v.result();
        var freshness = freshness(v);
        return new ResultListDTO(
                r.id(),
                r.reviewId(),
                v.item(),
                v.practice().slug(),
                name(v),
                r.outcome(),
                r.severity(),
                permitted ? r.summary() : null,
                v.review().getOrigin(),
                r.recordedAt(),
                freshness.currentness(),
                freshness.unverifiableReason(),
                freshness.capturedAt(),
                markTime(activeMarks, ResultMarkKind.INCORRECT),
                markTime(activeMarks, ResultMarkKind.ACCEPTED),
                permitted
                        ? children.stream()
                                .map(p -> new ProblemSummaryDTO(p.getId(), p.getSeverity(), p.getSummary()))
                                .toList()
                        : List.of());
    }

    private static @Nullable Instant markTime(List<ResultMark> active, ResultMarkKind kind) {
        return markOfKind(active, kind).map(ResultMark::getCreatedAt).orElse(null);
    }

    private static Optional<ResultMark> markOfKind(List<ResultMark> active, ResultMarkKind kind) {
        return active.stream().filter(m -> m.getKind() == kind).findFirst();
    }

    /** The detail of {@code r}, which {@code v} views: the detail shows the full record that a view does not carry. */
    ResultDetailDTO detail(Result r, ResultView v, boolean permitted, ResultFollowUps.Read read) {
        if (!r.getId().equals(v.result().id())) throw new IllegalArgumentException("The view shows another result");
        var freshness = freshness(v);
        var activeMarks =
                marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(r.getWorkspaceId(), List.of(r.getId()));
        var incorrectMark = markOfKind(activeMarks, ResultMarkKind.INCORRECT).orElse(null);
        return new ResultDetailDTO(
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().slug(),
                name(v),
                r.getOutcome(),
                r.getSeverity(),
                permitted ? r.getSummary() : null,
                v.review().getOrigin(),
                r.getRecordedAt(),
                freshness.currentness(),
                freshness.unverifiableReason(),
                freshness.capturedAt(),
                incorrectMark == null ? null : incorrectMark.getCreatedAt(),
                incorrectMark == null ? null : incorrectMark.getReason(),
                markTime(activeMarks, ResultMarkKind.ACCEPTED),
                r.getPracticeVersionId() == null
                        ? null
                        : r.getPracticeVersionId().toString(),
                v.version() == null ? null : v.version().number(),
                permitted ? r.getItemVersion() : null,
                read.reviewedHead(),
                incorrectMark == null ? read.followUps() : List.of(),
                permitted ? r.getExplanation() : null,
                evidence(r, permitted),
                permitted ? notRead(r.getWorkspaceId(), List.of(r)).get(r.getId()) : null,
                problems(r).stream().map(p -> problem(p, permitted)).toList(),
                example(r, permitted),
                facts(r, permitted),
                r.getEndedAt(),
                r.getEndReason(),
                ownFeedback(r.getWorkspaceId(), List.of(r.facts())).getOrDefault(r.getId(), List.of()));
    }

    /**
     * The evidence of {@code r}. None when a citation of its evidence, its open questions or its example names no source
     * kind: a migrated result can hold one, as can the empty citation that a person's erasure keeps to withhold a
     * migrated result. A history read serves such a result's words, and its evidence stays withheld.
     */
    public @Nullable ResultEvidenceDTO evidence(Result r, boolean permitted) {
        return permitted && r.getEvidence() != null && namesItsSources(r)
                ? json.convertValue(r.getEvidence(), ResultEvidenceDTO.class)
                : null;
    }

    private static boolean namesItsSources(Result r) {
        return EvidenceSources.sourceKinds(r.getEvidence(), r.getExample()) != null;
    }

    /** The citations of a problem that name their source kind, which every served citation does. */
    private static List<EvidenceCitationDTO> named(List<EvidenceCitationDTO> citations) {
        return citations.stream()
                .filter(citation -> citation.sourceKind() != null)
                .toList();
    }

    public @Nullable ResultExampleDTO example(Result r, boolean permitted) {
        return permitted && r.getExample() != null && namesItsSources(r)
                ? json.convertValue(r.getExample(), ResultExampleDTO.class)
                : null;
    }

    public @Nullable WorkflowFacts facts(Result r, boolean permitted) {
        return permitted && r.getFacts() != null
                ? json.convertValue(CredentialForm.withoutValues(r.getFacts()), WorkflowFacts.class)
                : null;
    }

    public ResultMarkDTO mark(long ws, ResultMark m) {
        var ids = Stream.of(m.getCreatedById(), m.getRemovedById())
                .filter(Objects::nonNull)
                .toList();
        var accounts = references.accounts(ws, ids);
        var createdBy = m.getCreatedById();
        var removedBy = m.getRemovedById();
        return new ResultMarkDTO(
                m.getId(),
                m.getResultId(),
                m.getKind(),
                m.getReason(),
                createdBy == null ? null : accounts.get(createdBy),
                m.getCreatedAt(),
                removedBy == null ? null : accounts.get(removedBy),
                m.getRemovedAt(),
                m.getRemovalReason());
    }

    public List<ReviewBoundFeedbackDTO> boundFeedback(Result r) {
        return communication.boundFeedback(r.getWorkspaceId(), r.getId()).stream()
                .map(row -> new ReviewBoundFeedbackDTO(
                        row.getId(), row.getDestination(), row.getState(), row.getDeliveredAt(), row.getWithdrawn()))
                .toList();
    }

    /** {@link ResultFeedback#own} for each developer of {@code results}, keyed by result id. */
    public Map<UUID, List<OwnFeedbackRefDTO>> ownFeedback(long workspaceId, Collection<ResultFacts> results) {
        Map<UUID, List<OwnFeedbackRefDTO>> byResult = new HashMap<>();
        results.stream()
                .filter(result -> result.workspaceId() == workspaceId && result.developerId() != null)
                .collect(Collectors.groupingBy(
                        result -> Objects.requireNonNull(result.developerId()),
                        Collectors.mapping(ResultFacts::id, Collectors.toSet())))
                .forEach((developer, ids) -> byResult.putAll(feedback.own(workspaceId, developer, ids)));
        return byResult;
    }
}
