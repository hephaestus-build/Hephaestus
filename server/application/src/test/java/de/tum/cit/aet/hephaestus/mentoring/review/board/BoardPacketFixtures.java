package de.tum.cit.aet.hephaestus.mentoring.review.board;

import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Sealed rows of a board review as the reader returns them, with no database. */
public final class BoardPacketFixtures {
    private BoardPacketFixtures() {}

    /** A result of {@code practiceId} with one problem when it is {@code NOT_MET}. */
    public static SealedBoardResult result(
            long practiceId, ResultOutcome outcome, String summary, UUID versionId, Instant recordedAt) {
        return result(UUID.randomUUID(), practiceId, outcome, summary, versionId, recordedAt);
    }

    static SealedBoardResult result(
            UUID id, long practiceId, ResultOutcome outcome, String summary, UUID versionId, Instant recordedAt) {
        var problems = outcome == ResultOutcome.NOT_MET
                ? List.of(new Problem(UUID.randomUUID(), "key:" + practiceId + "-" + summary, summary, "Add a route"))
                : List.<Problem>of();
        return result(id, practiceId, outcome, summary, versionId, recordedAt, problems);
    }

    /** A problem of a seeded result: its identity within the practice, and the next step it names, if any. */
    record Problem(
            UUID id,
            String identity,
            String summary,
            @Nullable String nextStep) {}

    static SealedBoardResult result(
            UUID id,
            long practiceId,
            ResultOutcome outcome,
            String summary,
            UUID versionId,
            Instant recordedAt,
            List<Problem> seeded) {
        var problems = seeded.stream()
                .map(each -> new AdmittedProblemSnapshot(each.id(), problem(each.summary(), each.nextStep())))
                .toList();
        var candidate = new ResultCandidate(
                practiceId,
                practiceId + 100,
                7,
                versionId.toString(),
                About.WORK,
                outcome,
                summary,
                "Explanation of " + summary,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                problems.stream().map(AdmittedProblemSnapshot::candidate).toList());
        var identities = seeded.stream().collect(Collectors.toMap(Problem::id, Problem::identity));
        return new SealedBoardResult(
                new AdmittedResultSnapshot(id, candidate, problems), null, versionId, recordedAt, identities);
    }

    /**
     * A not-met result as a real review writes one: a 120-character summary, 400-character explanations and a
     * 150-character next step.
     */
    static SealedBoardResult wordy(long practiceId, UUID versionId, Instant recordedAt) {
        return wordy(practiceId, versionId, recordedAt, "e".repeat(400));
    }

    /** As above, with this explanation. */
    static SealedBoardResult wordy(long practiceId, UUID versionId, Instant recordedAt, String explanation) {
        String summary = "s".repeat(120);
        var problem = new ProblemCandidate(
                0,
                "route-fallback",
                Severity.MINOR,
                summary,
                explanation,
                List.of(),
                new DutyBasis("Plan a fallback", 0, summary),
                "n".repeat(150));
        var problems = List.of(new AdmittedProblemSnapshot(UUID.randomUUID(), problem));
        var candidate = new ResultCandidate(
                practiceId,
                practiceId + 100,
                7,
                versionId.toString(),
                About.WORK,
                ResultOutcome.NOT_MET,
                summary,
                explanation,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of(problem));
        return new SealedBoardResult(
                new AdmittedResultSnapshot(UUID.randomUUID(), candidate, problems),
                null,
                versionId,
                recordedAt,
                Map.of(problems.getFirst().id(), "key:route-fallback-" + practiceId));
    }

    /** The row of a practice with this name. */
    static SealedBoardResult named(SealedBoardResult row, String practiceName) {
        return new SealedBoardResult(
                row.result(), practiceName, row.versionId(), row.recordedAt(), row.problemIdentities());
    }

    /** The row with these quotes as its citations: each problem's, and the observation's own. */
    static SealedBoardResult citing(SealedBoardResult row, String... quotes) {
        var citations = Stream.of(quotes)
                .map(quote -> new EvidenceCitation(
                        new SourceKind("design.board.elements"),
                        "main.txt",
                        "main.txt",
                        null,
                        null,
                        1,
                        1,
                        quote,
                        null,
                        null))
                .toList();
        var was = row.result().candidate();
        var problems = row.result().problems().stream()
                .map(each -> {
                    var of = each.candidate();
                    return new AdmittedProblemSnapshot(
                            each.id(),
                            new ProblemCandidate(
                                    of.position(),
                                    of.key(),
                                    of.severity(),
                                    of.summary(),
                                    of.explanation(),
                                    citations,
                                    of.basis(),
                                    of.nextStep()));
                })
                .toList();
        var candidate = new ResultCandidate(
                was.practiceId(),
                was.practiceVersionId(),
                was.itemId(),
                was.revision(),
                was.about(),
                was.outcome(),
                was.summary(),
                was.explanation(),
                new ResultEvidence(citations, null, null, List.of()),
                was.example(),
                was.facts(),
                problems.stream().map(AdmittedProblemSnapshot::candidate).toList());
        return new SealedBoardResult(
                new AdmittedResultSnapshot(row.result().id(), candidate, problems),
                row.practiceName(),
                row.versionId(),
                row.recordedAt(),
                row.problemIdentities());
    }

    static ProblemCandidate problem(String summary, @Nullable String nextStep) {
        return new ProblemCandidate(
                0,
                "route-fallback",
                Severity.MINOR,
                summary,
                "Explanation of " + summary,
                List.of(),
                new DutyBasis("Plan a fallback", 0, summary),
                nextStep);
    }
}
