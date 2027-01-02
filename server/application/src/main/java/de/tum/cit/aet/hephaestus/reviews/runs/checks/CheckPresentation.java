package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.Freshness;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckExampleDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ClaimBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.disputes.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.disputes.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.CheckMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.OpenQuestionDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto.ReviewBoundFeedbackDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CheckPresentation {
    private final CheckMarkRepository marks;
    private final FindingRepository findings;
    private final ProblemRepository problems;
    private final ProblemRecords records;
    private final EvidenceRepository evidenceRows;
    private final CheckProofMapper proof;
    private final ProductReferenceQuery references;
    private final CheckCommunicationRepository communication;
    private final OwnerScope owners;
    private final CheckFeedback feedback;
    private final NotReadLines notRead;
    private final JsonMapper json;

    /** What Hephaestus did not read for each of {@code readable}, by check id; absent when it left nothing out. */
    public Map<UUID, String> notRead(long workspaceId, Collection<ReviewCheck> readable) {
        return notRead.of(workspaceId, readable);
    }

    public String name(CheckView view) {
        return view.version() == null || view.version().name() == null
                ? "Unknown practice version"
                : Objects.requireNonNull(view.version().name());
    }

    public Currentness currentness(CheckView view) {
        return freshness(view).currentness();
    }

    public Freshness freshness(CheckView view) {
        return CheckVisibilityPolicy.freshness(
                view.check(), view.version(), view.practice().current(), view.sourceFreshness());
    }

    public @Nullable Instant markedAt(ReviewCheck check, CheckMarkKind kind) {
        return marks
                .findByWorkspaceIdAndCheckIdOrderByCreatedAtDescIdDesc(check.getWorkspaceId(), check.getId())
                .stream()
                .filter(m -> m.getKind() == kind && m.getRemovedAt() == null)
                .map(CheckMark::getCreatedAt)
                .findFirst()
                .orElse(null);
    }

    /** The problems that the check saw, in its order. */
    public List<Finding> problems(ReviewCheck check) {
        return findings.findSeen(check.getWorkspaceId(), List.of(check.getId()));
    }

    static String statement(Finding seen) {
        return Objects.requireNonNullElse(seen.getStatement(), "Erased text");
    }

    /** One problem as a check saw it. {@link #problems(long, Collection, Set, QuoteAccess)} reads many at once. */
    public ProblemDTO problem(Finding seen, boolean permitted, QuoteAccess access) {
        var shown = problems(
                seen.getWorkspaceId(), List.of(seen), permitted ? Set.of(seen.getCheckId()) : Set.of(), access);
        return Objects.requireNonNull(shown.get(new Finding.ForProblem(seen.getCheckId(), seen.requireProblemId())));
    }

    /**
     * Each problem as its check saw it, by check and problem. The id is that of the problem, which is the same in each
     * check that saw it. A problem shows its words, its key and its quotes only when its check is in
     * {@code permitted}. A quote whose text ended is left out. A quote of work that the reader cannot open keeps its
     * place without its words.
     */
    public Map<Finding.ForProblem, ProblemDTO> problems(
            long workspaceId, Collection<Finding> seen, Set<UUID> permitted, QuoteAccess access) {
        var readable = seen.stream()
                .filter(finding -> permitted.contains(finding.getCheckId()))
                .toList();
        Map<UUID, String> keys = new HashMap<>();
        Map<Finding.ForProblem, List<EvidenceCitationDTO>> quotes = new HashMap<>();
        if (!readable.isEmpty()) {
            problems.findByWorkspaceIdAndIdIn(
                            workspaceId,
                            readable.stream().map(Finding::requireProblemId).collect(Collectors.toSet()))
                    .forEach(problem -> keys.put(problem.getId(), problem.getKey()));
            for (var row : evidenceRows.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(
                    workspaceId,
                    readable.stream().map(Finding::getCheckId).distinct().toList())) {
                var problemId = row.getProblemId();
                if (problemId != null && row.getQuote() != null)
                    quotes.computeIfAbsent(
                                    new Finding.ForProblem(row.getCheckId(), problemId), ignored -> new ArrayList<>())
                            .add(citation(CheckProofMapper.citation(row), access));
            }
        }
        Map<Finding.ForProblem, ProblemDTO> shown = new HashMap<>();
        for (var finding : seen) {
            var id = new Finding.ForProblem(finding.getCheckId(), finding.requireProblemId());
            boolean words = permitted.contains(finding.getCheckId());
            shown.put(
                    id,
                    new ProblemDTO(
                            finding.requireProblemId(),
                            finding.getId(),
                            Objects.requireNonNull(finding.getSeverity()),
                            words ? statement(finding) : "Evidence hidden",
                            finding.getCheckId(),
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
        return key != null && key.startsWith(CheckProofMapper.CHOSEN_KEY)
                ? key.substring(CheckProofMapper.CHOSEN_KEY.length())
                : null;
    }

    private EvidenceCitationDTO citation(EvidenceCitation quote, QuoteAccess access) {
        var shown = json.convertValue(quote, EvidenceCitationDTO.class);
        return access.mayOpen(quote.itemId())
                ? shown
                : shown.withoutQuote(
                        quote.itemId() == null
                                ? null
                                : access.links(List.of(quote.itemId())).get(quote.itemId()));
    }

    public List<CheckListDTO> lists(long workspaceId, Collection<CheckView> views, Set<UUID> permitted) {
        if (views.isEmpty()) return List.of();
        var ids = views.stream().map(v -> v.check().id()).toList();
        var marked = marks.findByWorkspaceIdAndCheckIdInAndRemovedAtIsNull(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(CheckMark::getCheckId));
        var severities = records.worstSeen(workspaceId, ids);
        var children = findings.findSeen(workspaceId, ids).stream().collect(Collectors.groupingBy(Finding::getCheckId));
        return views.stream()
                .map(v -> list(
                        v,
                        permitted.contains(v.check().id()),
                        marked.getOrDefault(v.check().id(), List.of()),
                        severities.get(v.check().id()),
                        children.getOrDefault(v.check().id(), List.of())))
                .toList();
    }

    private CheckListDTO list(
            CheckView v,
            boolean permitted,
            List<CheckMark> activeMarks,
            @Nullable Severity severity,
            List<Finding> children) {
        var r = v.check();
        var freshness = freshness(v);
        return new CheckListDTO(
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
                markTime(activeMarks, CheckMarkKind.INCORRECT),
                markTime(activeMarks, CheckMarkKind.ACCEPTED),
                permitted
                        ? children.stream()
                                .map(p -> new ProblemSummaryDTO(
                                        p.requireProblemId(), Objects.requireNonNull(p.getSeverity()), statement(p)))
                                .toList()
                        : List.of());
    }

    private static @Nullable Instant markTime(List<CheckMark> active, CheckMarkKind kind) {
        return markOfKind(active, kind).map(CheckMark::getCreatedAt).orElse(null);
    }

    private static Optional<CheckMark> markOfKind(List<CheckMark> active, CheckMarkKind kind) {
        return active.stream().filter(m -> m.getKind() == kind).findFirst();
    }

    /** The detail of {@code r}, which {@code v} views: the detail shows the full record that a view does not carry. */
    CheckDetailDTO detail(ReviewCheck r, CheckView v, boolean permitted, CheckFollowUps.Read read, QuoteAccess access) {
        if (!r.getId().equals(v.check().id())) throw new IllegalArgumentException("The view shows another check");
        var freshness = freshness(v);
        var activeMarks = marks.findByWorkspaceIdAndCheckIdInAndRemovedAtIsNull(r.getWorkspaceId(), List.of(r.getId()));
        var incorrectMark = markOfKind(activeMarks, CheckMarkKind.INCORRECT).orElse(null);
        var quotes = quotes(r, permitted);
        var seen = problems(r);
        var children = problems(r.getWorkspaceId(), seen, permitted ? Set.of(r.getId()) : Set.of(), access);
        return new CheckDetailDTO(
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
                markTime(activeMarks, CheckMarkKind.ACCEPTED),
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
                                children.get(new Finding.ForProblem(p.getCheckId(), p.requireProblemId()))))
                        .toList(),
                example(quotes, access),
                facts(r, permitted),
                ownFeedback(r.getWorkspaceId(), List.of(r.facts())).getOrDefault(r.getId(), List.of()));
    }

    /**
     * The evidence of {@code r}: its own quotes that still have their text, and its warrants. None when the check does
     * not name each source that it rests on, as a check of an earlier release can. A history read serves such a
     * check's words, and its evidence stays withheld.
     */
    public @Nullable CheckEvidenceDTO evidence(ReviewCheck r, boolean permitted, QuoteAccess access) {
        return evidence(quotes(r, permitted), access);
    }

    public @Nullable CheckExampleDTO example(ReviewCheck r, boolean permitted, QuoteAccess access) {
        return example(quotes(r, permitted), access);
    }

    /** What {@code r} rests on, when its evidence and its example are served. */
    private CheckProofMapper.@Nullable Quotes quotes(ReviewCheck r, boolean permitted) {
        return permitted && r.sourceKinds() != null
                ? proof.quotes(r.getWorkspaceId(), List.of(r)).get(r.getId())
                : null;
    }

    private @Nullable CheckEvidenceDTO evidence(CheckProofMapper.@Nullable Quotes quotes, QuoteAccess access) {
        if (quotes == null) return null;
        var evidence = quotes.evidence();
        return new CheckEvidenceDTO(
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

    private @Nullable CheckExampleDTO example(CheckProofMapper.@Nullable Quotes quotes, QuoteAccess access) {
        var example = quotes == null ? null : quotes.example();
        return example == null ? null : new CheckExampleDTO(citation(example.citation(), access), example.note());
    }

    public @Nullable WorkflowFacts facts(ReviewCheck r, boolean permitted) {
        return permitted && r.getFacts() != null
                ? json.convertValue(CredentialForm.withoutValues(r.getFacts()), WorkflowFacts.class)
                : null;
    }

    public CheckMarkDTO mark(long ws, CheckMark m) {
        var ids = Stream.of(m.getCreatedById(), m.getRemovedById())
                .filter(Objects::nonNull)
                .toList();
        var accounts = references.accounts(ws, ids);
        var createdBy = m.getCreatedById();
        var removedBy = m.getRemovedById();
        return new CheckMarkDTO(
                m.getId(),
                m.getCheckId(),
                m.getKind(),
                m.getReason(),
                createdBy == null ? null : accounts.get(createdBy),
                m.getCreatedAt(),
                removedBy == null ? null : accounts.get(removedBy),
                m.getRemovedAt(),
                m.getRemovalReason());
    }

    @Transactional(readOnly = true)
    public List<ReviewBoundFeedbackDTO> boundFeedback(ReviewCheck r) {
        owners.keepWorkspaceJob(r.getWorkspaceId());
        return communication.boundFeedback(r.getWorkspaceId(), List.of(r.getId())).stream()
                .map(row -> new ReviewBoundFeedbackDTO(
                        row.getId(),
                        FeedbackDestination.ON_WORK,
                        FeedbackState.DELIVERED,
                        row.getDeliveredAt(),
                        row.getWithdrawn()))
                .toList();
    }

    /** {@link CheckFeedback#own} for each developer of {@code checks}, keyed by check id. */
    public Map<UUID, List<OwnFeedbackRefDTO>> ownFeedback(long workspaceId, Collection<CheckFacts> checks) {
        Map<UUID, List<OwnFeedbackRefDTO>> byCheck = new HashMap<>();
        checks.stream()
                .filter(check ->
                        check.workspaceId() == workspaceId && !check.about().isWork())
                .collect(Collectors.groupingBy(
                        check -> Objects.requireNonNull(check.about().accountId()),
                        Collectors.mapping(CheckFacts::id, Collectors.toSet())))
                .forEach((developer, ids) -> byCheck.putAll(feedback.own(workspaceId, developer, ids)));
        return byCheck;
    }
}
