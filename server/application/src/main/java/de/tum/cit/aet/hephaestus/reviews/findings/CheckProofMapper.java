package de.tum.cit.aet.hephaestus.reviews.findings;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckExample;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ClaimBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.QuoteWriters;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The two directions between what a workflow concluded and its stored rows: a candidate becomes a check with its
 * {@link Evidence} rows, and the rows of an admitted check become its candidate again. A quote is a row and never
 * JSON, so a reader and an erasure find it by its item and its writers.
 */
@Component
@RequiredArgsConstructor
@NamedInterface(name = "admission", propagate = false)
public class CheckProofMapper {
    /** The prefix of a problem's key that the workflow chose. Any other key is the digest of the first quote. */
    public static final String CHOSEN_KEY = "key:";

    private final EvidenceRepository evidence;
    private final FindingRepository findings;
    private final ProblemRepository problems;
    private final JsonMapper json;

    /** {@link ReviewCheck#getWarrants()}: the words of {@link CheckEvidence} without its quotes. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Warrants(
            @Nullable SearchWarrant search,
            @Nullable InapplicabilityWarrant inapplicability,
            @Nullable List<Question> openQuestions) {}

    /** @param quote the ordinal of the {@link Evidence} row that the question quotes */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Question(
            String openQuestion,
            @Nullable String wouldSettleIt,
            @Nullable Integer quote) {}

    /** What a candidate stores beside its check row and its findings. */
    public record Written(
            @Nullable JsonNode warrants, @Nullable String exampleNote, List<Evidence> evidence) {}

    /**
     * The rows of a candidate's quotes, in one order: the check's own, those of its open questions, its example, then
     * those of each problem.
     *
     * @param problemOfPosition the stored problem that each problem of the candidate is a finding of, by its position
     */
    public Written rows(
            long workspaceId, UUID checkId, CheckCandidate candidate, Map<Integer, UUID> problemOfPosition) {
        var rows = new ArrayList<Evidence>();
        for (var citation : candidate.evidence().citations())
            rows.add(row(workspaceId, checkId, candidate, rows.size(), EvidenceUse.CLAIM, null, citation));
        var questions = new ArrayList<Question>();
        for (var question : candidate.evidence().openQuestions()) {
            Integer quote = null;
            if (question.citation() != null) {
                quote = rows.size();
                rows.add(row(workspaceId, checkId, candidate, quote, EvidenceUse.QUESTION, null, question.citation()));
            }
            questions.add(new Question(question.openQuestion(), question.wouldSettleIt(), quote));
        }
        var example = candidate.example();
        if (example != null)
            rows.add(row(workspaceId, checkId, candidate, rows.size(), EvidenceUse.EXAMPLE, null, example.citation()));
        for (var problem : candidate.problems()) {
            var stored = Objects.requireNonNull(problemOfPosition.get(problem.position()));
            for (var citation : problem.citations())
                rows.add(row(workspaceId, checkId, candidate, rows.size(), EvidenceUse.CLAIM, stored, citation));
        }
        var search = candidate.evidence().search();
        var inapplicability = candidate.evidence().inapplicability();
        var warrants = search == null && inapplicability == null && questions.isEmpty()
                ? null
                : json.valueToTree(new Warrants(search, inapplicability, questions.isEmpty() ? null : questions));
        return new Written(warrants, example == null ? null : example.note(), rows);
    }

    private static Evidence row(
            long workspaceId,
            UUID checkId,
            CheckCandidate candidate,
            int ordinal,
            EvidenceUse use,
            @Nullable UUID problemId,
            EvidenceCitation citation) {
        var anchor = citation.anchor();
        var proof = citation.verification();
        var writers = citation.writers();
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .checkId(checkId)
                .problemId(problemId)
                .ordinal(ordinal)
                .use(use)
                .itemId(citation.itemId() == null ? candidate.itemId() : citation.itemId())
                .revision(citation.commit() != null ? citation.commit() : anchor == null ? null : anchor.versionId())
                .source(citation.sourceKind().value())
                .sourcePath(citation.sourcePath())
                .path(citation.path())
                .side(citation.side() == null ? null : citation.side().name())
                .partType(anchor == null ? null : anchor.kind())
                .partNativeId(anchor == null ? null : anchor.elementId())
                .partScope(anchor == null ? null : anchor.snapshotKey())
                .partLabel(anchor == null ? null : anchor.labelAtCapture())
                .from(citation.startLine() == 0 ? null : citation.startLine())
                .to(citation.endLine() == 0 ? null : citation.endLine())
                .quote(citation.quote())
                .digest(proof == null ? CanonicalDigest.sha256Hex(citation.quote()) : proof.quoteSha256())
                .sourceDigest(proof == null ? null : proof.itemSha256())
                .writerKeys(writers == null ? null : writers.keys().toArray(String[]::new))
                .writerAccountIds(writers == null ? null : writers.accounts().toArray(Long[]::new))
                .call(citation.call())
                .build();
    }

    /**
     * The quote of a stored row, as the workflow gave it.
     *
     * @throws IllegalArgumentException when the text of the quote ended: the row then proves nothing to a new reader
     */
    public static EvidenceCitation citation(Evidence row) {
        var quote = row.getQuote();
        if (quote == null) throw new IllegalArgumentException("The text of a quote is gone.");
        // A part is an element of a board snapshot. Only such a quote names its revision by the part's version.
        var anchor = row.getPartNativeId() == null || row.getPartScope() == null || row.getRevision() == null
                ? null
                : new ElementAnchor(
                        row.getRevision(),
                        row.getPartScope(),
                        row.getPartNativeId(),
                        Objects.requireNonNullElse(row.getPartType(), ""),
                        Objects.requireNonNullElse(row.getPartLabel(), ""));
        return new EvidenceCitation(
                new SourceKind(row.getSource()),
                Objects.requireNonNullElse(row.getSourcePath(), ""),
                Objects.requireNonNullElse(row.getPath(), ""),
                row.getSide() == null ? null : CitationSide.valueOf(row.getSide()),
                anchor == null ? row.getRevision() : null,
                Objects.requireNonNullElse(row.getFrom(), 0),
                Objects.requireNonNullElse(row.getTo(), 0),
                quote,
                row.getSourceDigest() == null
                        ? null
                        : new CitationProof(
                                CitationVerificationStatus.VERIFIED, row.getSourceDigest(), row.getDigest()),
                anchor,
                null,
                null,
                row.getCall(),
                row.getItemId(),
                writers(row));
    }

    private static @Nullable QuoteWriters writers(Evidence row) {
        var keys = row.getWriterKeys();
        var accounts = row.getWriterAccountIds();
        return keys == null || accounts == null ? null : new QuoteWriters(List.of(keys), List.of(accounts));
    }

    /**
     * What a stored check rests on, as its rows hold it now.
     *
     * @param ofProblem the quotes of each problem that the check saw, by the problem's id
     * @param complete false when the text of a quote ended; that quote is left out
     */
    public record Quotes(
            CheckEvidence evidence,
            @Nullable CheckExample example,
            Map<UUID, List<EvidenceCitation>> ofProblem,
            boolean complete) {}

    /** The quotes and the warrants of each check. A read for a person still asks who may open each quoted item. */
    public Map<UUID, Quotes> quotes(long workspaceId, Collection<ReviewCheck> checks) {
        if (checks.isEmpty()) return Map.of();
        var rows = evidence
                .findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(
                        workspaceId,
                        checks.stream().map(ReviewCheck::getId).distinct().toList())
                .stream()
                .collect(Collectors.groupingBy(Evidence::getCheckId));
        var quotes = new HashMap<UUID, Quotes>();
        for (var check : checks)
            quotes.computeIfAbsent(check.getId(), id -> quotes(check, rows.getOrDefault(id, List.of())));
        return quotes;
    }

    private Quotes quotes(ReviewCheck check, List<Evidence> rows) {
        var kept = rows.stream().filter(row -> row.getQuote() != null).toList();
        var byOrdinal = kept.stream().collect(Collectors.toMap(Evidence::getOrdinal, CheckProofMapper::citation));
        var warrants = check.getWarrants() == null
                ? new Warrants(null, null, null)
                : json.convertValue(check.getWarrants(), Warrants.class);
        var questions = Objects.requireNonNullElse(warrants.openQuestions(), List.<Question>of()).stream()
                .map(question -> new OpenQuestion(
                        question.openQuestion(),
                        question.wouldSettleIt(),
                        question.quote() == null ? null : byOrdinal.get(question.quote())))
                .toList();
        var example = kept.stream()
                .filter(row -> row.getUse() == EvidenceUse.EXAMPLE)
                .findFirst()
                .map(row -> new CheckExample(citation(row), Objects.requireNonNullElse(check.getExampleNote(), "")))
                .orElse(null);
        return new Quotes(
                new CheckEvidence(
                        kept.stream()
                                .filter(row -> row.getUse() == EvidenceUse.CLAIM && row.getProblemId() == null)
                                .map(CheckProofMapper::citation)
                                .toList(),
                        warrants.search(),
                        warrants.inapplicability(),
                        questions),
                example,
                kept.stream()
                        .filter(row -> row.getProblemId() != null)
                        .collect(Collectors.groupingBy(
                                Evidence::getProblemId,
                                Collectors.mapping(CheckProofMapper::citation, Collectors.toList()))),
                kept.size() == rows.size());
    }

    public AdmittedCheckSnapshot snapshot(ReviewCheck check) {
        return Objects.requireNonNull(
                snapshots(check.getWorkspaceId(), List.of(check)).get(check.getId()));
    }

    /**
     * Each check with its problems, as they are stored. A problem's id is the id of its {@link Problem} row,
     * which is the same in each check that saw it.
     *
     * @throws IllegalArgumentException when a check is no admissible proof, or a quote or a basis of it is gone
     */
    private Map<UUID, AdmittedCheckSnapshot> snapshots(long workspaceId, Collection<ReviewCheck> checks) {
        if (checks.isEmpty()) return Map.of();
        var ids = checks.stream().map(ReviewCheck::getId).distinct().toList();
        var quotes = quotes(workspaceId, checks);
        var seen = findings.findSeen(workspaceId, ids);
        var keys = seen.isEmpty()
                ? Map.<UUID, String>of()
                : problems
                        .findByWorkspaceIdAndIdIn(
                                workspaceId,
                                seen.stream().map(Finding::requireProblemId).collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(Problem::getId, Problem::getKey));
        var children = seen.stream().collect(Collectors.groupingBy(Finding::getCheckId));
        var snapshots = new HashMap<UUID, AdmittedCheckSnapshot>();
        for (var check : checks)
            snapshots.computeIfAbsent(
                    check.getId(),
                    id -> snapshot(
                            check, Objects.requireNonNull(quotes.get(id)), children.getOrDefault(id, List.of()), keys));
        return snapshots;
    }

    private AdmittedCheckSnapshot snapshot(
            ReviewCheck check, Quotes quotes, List<Finding> seen, Map<UUID, String> keys) {
        if (!check.isAdmissibleProof())
            throw new IllegalArgumentException("Archived or redacted proof cannot be admitted.");
        if (!quotes.complete()) throw new IllegalArgumentException("The text of a quote is gone.");
        var children = seen.stream()
                .map(finding -> {
                    if (finding.getBasis() == null)
                        throw new IllegalArgumentException("The problem has no verifiable basis.");
                    var key = Objects.requireNonNull(keys.get(finding.requireProblemId()));
                    return new AdmittedProblemSnapshot(
                            finding.requireProblemId(),
                            new ProblemCandidate(
                                    Objects.requireNonNull(finding.getPosition()),
                                    key.startsWith(CHOSEN_KEY) ? key.substring(CHOSEN_KEY.length()) : null,
                                    Objects.requireNonNull(finding.getSeverity()),
                                    Objects.requireNonNull(finding.getStatement()),
                                    Objects.requireNonNull(finding.getExplanation()),
                                    quotes.ofProblem().getOrDefault(finding.requireProblemId(), List.of()),
                                    json.convertValue(finding.getBasis(), ClaimBasis.class),
                                    finding.getNextStep()));
                })
                .toList();
        return new AdmittedCheckSnapshot(
                check.getId(),
                new CheckCandidate(
                        check.getPracticeId(),
                        Objects.requireNonNull(check.getPracticeVersionId()),
                        check.getItemId(),
                        Objects.requireNonNull(check.getRevision()),
                        check.about(),
                        check.getOutcome(),
                        Objects.requireNonNull(check.getSummary()),
                        Objects.requireNonNull(check.getExplanation()),
                        quotes.evidence(),
                        quotes.example(),
                        check.getFacts() == null ? null : json.convertValue(check.getFacts(), WorkflowFacts.class),
                        children.stream()
                                .map(AdmittedProblemSnapshot::candidate)
                                .toList()),
                children);
    }
}
