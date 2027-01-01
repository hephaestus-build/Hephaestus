package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.OpenQuestionDTO;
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
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import java.time.Instant;
import java.util.ArrayList;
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
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultPresentation {
    private final ResultMarkRepository marks;
    private final FindingRepository findings;
    private final ProblemRepository problems;
    private final ProblemRecords records;
    private final EvidenceRepository evidenceRows;
    private final ResultProofMapper proof;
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

    /** The problems that the result saw, in its order. */
    public List<Finding> problems(Result result) {
        return findings.findSeen(result.getWorkspaceId(), List.of(result.getId()));
    }

    /**
     * The words of a problem that a result saw. An erasure takes the words of a problem of migrated history and keeps
     * its row.
     */
    static String statement(Finding seen) {
        return Objects.requireNonNullElse(seen.getStatement(), EvidenceVersion.CLEARED_SUMMARY);
    }

    /** One problem as a result saw it. {@link #problems(long, Collection, Set, QuoteAccess)} reads many at once. */
    public ProblemDTO problem(Finding seen, boolean permitted, QuoteAccess access) {
        var shown = problems(
                seen.getWorkspaceId(), List.of(seen), permitted ? Set.of(seen.getResultId()) : Set.of(), access);
        return Objects.requireNonNull(shown.get(new Finding.ForProblem(seen.getResultId(), seen.requireProblemId())));
    }

    /**
     * Each problem as its result saw it, by result and problem. The id is that of the problem, which is the same in each
     * result that saw it. A problem shows its words, its key and its quotes only when its result is in
     * {@code permitted}. A quote whose text ended is left out. A quote of work that the reader cannot open keeps its
     * place without its words.
     */
    public Map<Finding.ForProblem, ProblemDTO> problems(
            long workspaceId, Collection<Finding> seen, Set<UUID> permitted, QuoteAccess access) {
        var readable = seen.stream()
                .filter(finding -> permitted.contains(finding.getResultId()))
                .toList();
        Map<UUID, String> keys = new HashMap<>();
        Map<Finding.ForProblem, List<EvidenceCitationDTO>> quotes = new HashMap<>();
        if (!readable.isEmpty()) {
            problems.findByWorkspaceIdAndIdIn(
                            workspaceId,
                            readable.stream().map(Finding::requireProblemId).collect(Collectors.toSet()))
                    .forEach(problem -> keys.put(problem.getId(), problem.getKey()));
            for (var row : evidenceRows.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(
                    workspaceId,
                    readable.stream().map(Finding::getResultId).distinct().toList())) {
                var problemId = row.getProblemId();
                if (problemId != null && row.getQuote() != null)
                    quotes.computeIfAbsent(new Finding.ForProblem(row.getResultId(), problemId), ignored -> new ArrayList<>())
                            .add(citation(ResultProofMapper.citation(row), access));
            }
        }
        Map<Finding.ForProblem, ProblemDTO> shown = new HashMap<>();
        for (var finding : seen) {
            var id = new Finding.ForProblem(finding.getResultId(), finding.requireProblemId());
            boolean words = permitted.contains(finding.getResultId());
            shown.put(
                    id,
                    new ProblemDTO(
                            finding.requireProblemId(),
                            finding.getId(),
                            Objects.requireNonNull(finding.getSeverity()),
                            words ? statement(finding) : "Evidence hidden",
                            finding.getResultId(),
                            Objects.requireNonNull(finding.getPosition()),
                            words ? chosenKey(keys.get(finding.requireProblemId())) : null,
                            words ? finding.getExplanation() : null,
                            quotes.getOrDefault(id, List.of()),
                            words && finding.getBasis() != null
                                    ? json.convertValue(finding.getBasis(), ClaimBasis.class)
                                    : null,
                            words ? finding.getNextStep() : null));
        }
        return shown;
    }

    /** The key that the workflow chose for the problem. A problem that the digest of its first quote names has none. */
    private static @Nullable String chosenKey(@Nullable String key) {
        return key != null && key.startsWith(ResultProofMapper.CHOSEN_KEY)
                ? key.substring(ResultProofMapper.CHOSEN_KEY.length())
                : null;
    }

    private EvidenceCitationDTO citation(EvidenceCitation quote, QuoteAccess access) {
        var shown = json.convertValue(quote, EvidenceCitationDTO.class);
        return access.mayOpen(quote.itemId()) ? shown : shown.withoutQuote(access.link(quote.itemId()));
    }

    public List<ResultListDTO> lists(long workspaceId, Collection<ResultView> views, Set<UUID> permitted) {
        if (views.isEmpty()) return List.of();
        var ids = views.stream().map(v -> v.result().id()).toList();
        var marked = marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(ResultMark::getResultId));
        var severities = records.worstSeen(workspaceId, ids);
        var children =
                findings.findSeen(workspaceId, ids).stream().collect(Collectors.groupingBy(Finding::getResultId));
        return views.stream()
                .map(v -> list(
                        v,
                        permitted.contains(v.result().id()),
                        marked.getOrDefault(v.result().id(), List.of()),
                        severities.get(v.result().id()),
                        children.getOrDefault(v.result().id(), List.of())))
                .toList();
    }

    private ResultListDTO list(
            ResultView v,
            boolean permitted,
            List<ResultMark> activeMarks,
            @Nullable Severity severity,
            List<Finding> children) {
        var r = v.result();
        var freshness = freshness(v);
        return new ResultListDTO(
                r.id(),
                r.reviewId(),
                v.item(),
                v.practice().slug(),
                name(v),
                r.outcome(),
                severity,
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
                                .map(p -> new ProblemSummaryDTO(
                                        p.requireProblemId(), Objects.requireNonNull(p.getSeverity()), statement(p)))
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
    ResultDetailDTO detail(Result r, ResultView v, boolean permitted, ResultFollowUps.Read read, QuoteAccess access) {
        if (!r.getId().equals(v.result().id())) throw new IllegalArgumentException("The view shows another result");
        var freshness = freshness(v);
        var activeMarks =
                marks.findByWorkspaceIdAndResultIdInAndRemovedAtIsNull(r.getWorkspaceId(), List.of(r.getId()));
        var incorrectMark = markOfKind(activeMarks, ResultMarkKind.INCORRECT).orElse(null);
        var quotes = quotes(r, permitted);
        var seen = problems(r);
        var children = problems(r.getWorkspaceId(), seen, permitted ? Set.of(r.getId()) : Set.of(), access);
        return new ResultDetailDTO(
                r.getId(),
                r.getReviewId(),
                v.item(),
                v.practice().slug(),
                name(v),
                r.getOutcome(),
                records.worstSeen(r.getWorkspaceId(), List.of(r.getId())).get(r.getId()),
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
                permitted ? r.getRevision() : null,
                read.reviewedHead(),
                incorrectMark == null ? read.followUps() : List.of(),
                permitted ? r.getExplanation() : null,
                evidence(quotes, access),
                permitted ? notRead(r.getWorkspaceId(), List.of(r)).get(r.getId()) : null,
                seen.stream()
                        .map(p -> Objects.requireNonNull(
                                children.get(new Finding.ForProblem(p.getResultId(), p.requireProblemId()))))
                        .toList(),
                example(quotes, access),
                facts(r, permitted),
                ownFeedback(r.getWorkspaceId(), List.of(r.facts())).getOrDefault(r.getId(), List.of()));
    }

    /**
     * The evidence of {@code r}: its own quotes that still have their text, and its warrants. None when the result does
     * not name each source that it rests on, as a result of an earlier release can. A history read serves such a
     * result's words, and its evidence stays withheld.
     */
    public @Nullable ResultEvidenceDTO evidence(Result r, boolean permitted, QuoteAccess access) {
        return evidence(quotes(r, permitted), access);
    }

    public @Nullable ResultExampleDTO example(Result r, boolean permitted, QuoteAccess access) {
        return example(quotes(r, permitted), access);
    }

    /** What {@code r} rests on, when its evidence and its example are served. */
    private ResultProofMapper.@Nullable Quotes quotes(Result r, boolean permitted) {
        return permitted && r.sourceKinds() != null
                ? proof.quotes(r.getWorkspaceId(), List.of(r)).get(r.getId())
                : null;
    }

    private @Nullable ResultEvidenceDTO evidence(ResultProofMapper.@Nullable Quotes quotes, QuoteAccess access) {
        if (quotes == null) return null;
        var evidence = quotes.evidence();
        return new ResultEvidenceDTO(
                evidence.citations().stream()
                        .map(quote -> citation(quote, access))
                        .toList(),
                evidence.search(),
                evidence.inapplicability(),
                evidence.openQuestions().stream()
                        .map(question -> {
                            var shown = json.convertValue(question, OpenQuestionDTO.class);
                            return question.citation() == null
                                    ? shown
                                    : new OpenQuestionDTO(
                                            shown.openQuestion(),
                                            shown.wouldSettleIt(),
                                            citation(question.citation(), access));
                        })
                        .toList());
    }

    private @Nullable ResultExampleDTO example(ResultProofMapper.@Nullable Quotes quotes, QuoteAccess access) {
        var example = quotes == null ? null : quotes.example();
        return example == null ? null : new ResultExampleDTO(citation(example.citation(), access), example.note());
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
                .filter(result ->
                        result.workspaceId() == workspaceId && !result.about().isWork())
                .collect(Collectors.groupingBy(
                        result -> Objects.requireNonNull(result.about().accountId()),
                        Collectors.mapping(ResultFacts::id, Collectors.toSet())))
                .forEach((developer, ids) -> byResult.putAll(feedback.own(workspaceId, developer, ids)));
        return byResult;
    }
}
