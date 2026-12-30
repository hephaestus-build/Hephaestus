package de.tum.cit.aet.hephaestus.reviews.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ClaimBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.QuoteWriters;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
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
 * The two directions between what a workflow concluded and its stored rows: a candidate becomes a result with its
 * {@link Evidence} rows, and the rows of an admitted result become its candidate again. A quote is a row and never
 * JSON, so a reader and an erasure find it by its item and its writers.
 */
@Component
@RequiredArgsConstructor
@NamedInterface(name = "admission", propagate = false)
public class ResultProofMapper {
    /** The prefix of a problem's key that the workflow chose. Any other key is the digest of the first quote. */
    public static final String CHOSEN_KEY = "key:";

    private final EvidenceRepository evidence;
    private final SightingRepository sightings;
    private final ProblemRepository problems;
    private final JsonMapper json;

    /** {@link Result#getWarrants()}: the words of {@link ResultEvidence} without its quotes. */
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

    /** What a candidate stores beside its result row and its sightings. */
    record Written(@Nullable JsonNode warrants, @Nullable String exampleNote, List<Evidence> evidence) {}

    /**
     * The rows of a candidate's quotes, in one order: the result's own, those of its open questions, its example, then
     * those of each problem.
     *
     * @param problemOfPosition the stored problem that each problem of the candidate is a sighting of, by its position
     */
    Written rows(long workspaceId, UUID resultId, ResultCandidate candidate, Map<Integer, UUID> problemOfPosition) {
        var rows = new ArrayList<Evidence>();
        for (var citation : candidate.evidence().citations())
            rows.add(row(workspaceId, resultId, candidate, rows.size(), EvidenceUse.CLAIM, null, citation));
        var questions = new ArrayList<Question>();
        for (var question : candidate.evidence().openQuestions()) {
            Integer quote = null;
            if (question.citation() != null) {
                quote = rows.size();
                rows.add(row(workspaceId, resultId, candidate, quote, EvidenceUse.QUESTION, null, question.citation()));
            }
            questions.add(new Question(question.openQuestion(), question.wouldSettleIt(), quote));
        }
        var example = candidate.example();
        if (example != null)
            rows.add(row(workspaceId, resultId, candidate, rows.size(), EvidenceUse.EXAMPLE, null, example.citation()));
        for (var problem : candidate.problems()) {
            var stored = Objects.requireNonNull(problemOfPosition.get(problem.position()));
            for (var citation : problem.citations())
                rows.add(row(workspaceId, resultId, candidate, rows.size(), EvidenceUse.CLAIM, stored, citation));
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
            UUID resultId,
            ResultCandidate candidate,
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
                .resultId(resultId)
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
     * The candidate as {@link #snapshot} gives it back after it was stored. A stored quote names its item, and it does
     * not hold what only the run knew: how its line changed and who wrote it there. A stored problem does not hold
     * which earlier problem the workflow named: its snapshot has the id.
     */
    public static ResultCandidate asStored(ResultCandidate candidate) {
        var evidence = candidate.evidence();
        var example = candidate.example();
        return new ResultCandidate(
                candidate.practiceId(),
                candidate.practiceVersionId(),
                candidate.itemId(),
                candidate.revision(),
                candidate.about(),
                candidate.outcome(),
                candidate.summary(),
                candidate.explanation(),
                new ResultEvidence(
                        evidence.citations().stream()
                                .map(quote -> asStored(candidate, quote))
                                .toList(),
                        evidence.search(),
                        evidence.inapplicability(),
                        evidence.openQuestions().stream()
                                .map(question -> new OpenQuestion(
                                        question.openQuestion(),
                                        question.wouldSettleIt(),
                                        question.citation() == null ? null : asStored(candidate, question.citation())))
                                .toList()),
                example == null ? null : new ResultExample(asStored(candidate, example.citation()), example.note()),
                candidate.facts(),
                candidate.problems().stream()
                        .map(problem -> new ProblemCandidate(
                                problem.position(),
                                problem.key(),
                                problem.severity(),
                                problem.summary(),
                                problem.explanation(),
                                problem.citations().stream()
                                        .map(quote -> asStored(candidate, quote))
                                        .toList(),
                                problem.basis(),
                                problem.nextStep()))
                        .toList());
    }

    private static EvidenceCitation asStored(ResultCandidate candidate, EvidenceCitation quote) {
        return new EvidenceCitation(
                quote.sourceKind(),
                quote.sourcePath(),
                quote.path(),
                quote.side(),
                quote.commit(),
                quote.startLine(),
                quote.endLine(),
                quote.quote(),
                quote.verification(),
                quote.anchor(),
                null,
                null,
                quote.call(),
                quote.itemId() == null ? candidate.itemId() : quote.itemId(),
                quote.writers());
    }

    /**
     * What a stored result rests on, as its rows hold it now.
     *
     * @param ofProblem the quotes of each problem that the result saw, by the problem's id
     * @param complete false when the text of a quote ended; that quote is left out
     */
    public record Quotes(
            ResultEvidence evidence,
            @Nullable ResultExample example,
            Map<UUID, List<EvidenceCitation>> ofProblem,
            boolean complete) {}

    /** The quotes and the warrants of each result. A read for a person still asks who may open each quoted item. */
    public Map<UUID, Quotes> quotes(long workspaceId, Collection<Result> results) {
        if (results.isEmpty()) return Map.of();
        var rows = evidence
                .findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(
                        workspaceId,
                        results.stream().map(Result::getId).distinct().toList())
                .stream()
                .collect(Collectors.groupingBy(Evidence::getResultId));
        var quotes = new HashMap<UUID, Quotes>();
        for (var result : results)
            quotes.computeIfAbsent(result.getId(), id -> quotes(result, rows.getOrDefault(id, List.of())));
        return quotes;
    }

    private Quotes quotes(Result result, List<Evidence> rows) {
        var kept = rows.stream().filter(row -> row.getQuote() != null).toList();
        var byOrdinal = kept.stream().collect(Collectors.toMap(Evidence::getOrdinal, ResultProofMapper::citation));
        var warrants = result.getWarrants() == null
                ? new Warrants(null, null, null)
                : json.convertValue(result.getWarrants(), Warrants.class);
        var questions = Objects.requireNonNullElse(warrants.openQuestions(), List.<Question>of()).stream()
                .map(question -> new OpenQuestion(
                        question.openQuestion(),
                        question.wouldSettleIt(),
                        question.quote() == null ? null : byOrdinal.get(question.quote())))
                .toList();
        var example = kept.stream()
                .filter(row -> row.getUse() == EvidenceUse.EXAMPLE)
                .findFirst()
                .map(row -> new ResultExample(citation(row), Objects.requireNonNullElse(result.getExampleNote(), "")))
                .orElse(null);
        return new Quotes(
                new ResultEvidence(
                        kept.stream()
                                .filter(row -> row.getUse() == EvidenceUse.CLAIM && row.getProblemId() == null)
                                .map(ResultProofMapper::citation)
                                .toList(),
                        warrants.search(),
                        warrants.inapplicability(),
                        questions),
                example,
                kept.stream()
                        .filter(row -> row.getProblemId() != null)
                        .collect(Collectors.groupingBy(
                                Evidence::getProblemId,
                                Collectors.mapping(ResultProofMapper::citation, Collectors.toList()))),
                kept.size() == rows.size());
    }

    public AdmittedResultSnapshot snapshot(Result result) {
        return Objects.requireNonNull(
                snapshots(result.getWorkspaceId(), List.of(result)).get(result.getId()));
    }

    /**
     * Each result with its problems, as {@link #asStored} of what the workflow gave. A problem's id is the id of its
     * {@link Problem} row, which is the same in each result that saw it.
     *
     * @throws IllegalArgumentException when a result is no admissible proof, or a quote or a basis of it is gone
     */
    public Map<UUID, AdmittedResultSnapshot> snapshots(long workspaceId, Collection<Result> results) {
        if (results.isEmpty()) return Map.of();
        var ids = results.stream().map(Result::getId).distinct().toList();
        var quotes = quotes(workspaceId, results);
        var seen = sightings.findSeen(workspaceId, ids);
        var keys = seen.isEmpty()
                ? Map.<UUID, String>of()
                : problems
                        .findByWorkspaceIdAndIdIn(
                                workspaceId,
                                seen.stream().map(Sighting::getProblemId).collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(Problem::getId, Problem::getKey));
        var children = seen.stream().collect(Collectors.groupingBy(Sighting::getResultId));
        var snapshots = new HashMap<UUID, AdmittedResultSnapshot>();
        for (var result : results)
            snapshots.computeIfAbsent(
                    result.getId(),
                    id -> snapshot(
                            result,
                            Objects.requireNonNull(quotes.get(id)),
                            children.getOrDefault(id, List.of()),
                            keys));
        return snapshots;
    }

    private AdmittedResultSnapshot snapshot(Result result, Quotes quotes, List<Sighting> seen, Map<UUID, String> keys) {
        if (!result.isAdmissibleProof())
            throw new IllegalArgumentException("Archived or redacted proof cannot be admitted.");
        if (!quotes.complete()) throw new IllegalArgumentException("The text of a quote is gone.");
        var children = seen.stream()
                .map(sighting -> {
                    if (sighting.getBasis() == null)
                        throw new IllegalArgumentException("The problem has no verifiable basis.");
                    var key = Objects.requireNonNull(keys.get(sighting.getProblemId()));
                    return new AdmittedProblemSnapshot(
                            sighting.getProblemId(),
                            new ProblemCandidate(
                                    Objects.requireNonNull(sighting.getPosition()),
                                    key.startsWith(CHOSEN_KEY) ? key.substring(CHOSEN_KEY.length()) : null,
                                    Objects.requireNonNull(sighting.getSeverity()),
                                    Objects.requireNonNull(sighting.getStatement()),
                                    Objects.requireNonNull(sighting.getExplanation()),
                                    quotes.ofProblem().getOrDefault(sighting.getProblemId(), List.of()),
                                    json.convertValue(sighting.getBasis(), ClaimBasis.class),
                                    sighting.getNextStep()));
                })
                .toList();
        return new AdmittedResultSnapshot(
                result.getId(),
                new ResultCandidate(
                        result.getPracticeId(),
                        Objects.requireNonNull(result.getPracticeVersionId()),
                        result.getItemId(),
                        Objects.requireNonNull(result.getRevision()),
                        result.about(),
                        result.getOutcome(),
                        Objects.requireNonNull(result.getSummary()),
                        Objects.requireNonNull(result.getExplanation()),
                        quotes.evidence(),
                        quotes.example(),
                        result.getFacts() == null ? null : json.convertValue(result.getFacts(), WorkflowFacts.class),
                        children.stream()
                                .map(AdmittedProblemSnapshot::candidate)
                                .toList()),
                children);
    }
}
