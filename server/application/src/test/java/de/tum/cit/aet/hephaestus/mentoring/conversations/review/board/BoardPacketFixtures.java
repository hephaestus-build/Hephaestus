package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.SealedBoardCheck;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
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

    /** A check of {@code practiceId} with one problem when it is {@code NOT_MET}. */
    public static SealedBoardCheck check(
            long practiceId, CheckOutcome outcome, String summary, UUID versionId, Instant recordedAt) {
        return check(UUID.randomUUID(), practiceId, outcome, summary, versionId, recordedAt);
    }

    static SealedBoardCheck check(
            UUID id, long practiceId, CheckOutcome outcome, String summary, UUID versionId, Instant recordedAt) {
        var problems = outcome == CheckOutcome.NOT_MET
                ? List.of(new Problem(UUID.randomUUID(), "key:" + practiceId + "-" + summary, summary, "Add a route"))
                : List.<Problem>of();
        return check(id, practiceId, outcome, summary, versionId, recordedAt, problems);
    }

    /** A problem of a seeded check: its identity within the practice, and the next step it names, if any. */
    record Problem(
            UUID id,
            String identity,
            String summary,
            @Nullable String nextStep) {}

    static SealedBoardCheck check(
            UUID id,
            long practiceId,
            CheckOutcome outcome,
            String summary,
            UUID versionId,
            Instant recordedAt,
            List<Problem> seeded) {
        var problems = seeded.stream()
                .map(each -> new AdmittedProblemSnapshot(each.id(), problem(each.summary(), each.nextStep())))
                .toList();
        var candidate = new CheckCandidate(
                practiceId,
                practiceId + 100,
                7,
                versionId.toString(),
                About.WORK,
                outcome,
                summary,
                "Explanation of " + summary,
                new CheckEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                problems.stream().map(AdmittedProblemSnapshot::candidate).toList());
        var identities = seeded.stream().collect(Collectors.toMap(Problem::id, Problem::identity));
        return new SealedBoardCheck(
                new AdmittedCheckSnapshot(id, candidate, problems), null, versionId, recordedAt, identities);
    }

    /**
     * A not-met check as a real review writes one: a 120-character summary, 400-character explanations and a
     * 150-character next step.
     */
    static SealedBoardCheck wordy(long practiceId, UUID versionId, Instant recordedAt) {
        return wordy(practiceId, versionId, recordedAt, "e".repeat(400));
    }

    /** As above, with this explanation. */
    static SealedBoardCheck wordy(long practiceId, UUID versionId, Instant recordedAt, String explanation) {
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
        var candidate = new CheckCandidate(
                practiceId,
                practiceId + 100,
                7,
                versionId.toString(),
                About.WORK,
                CheckOutcome.NOT_MET,
                summary,
                explanation,
                new CheckEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of(problem));
        return new SealedBoardCheck(
                new AdmittedCheckSnapshot(UUID.randomUUID(), candidate, problems),
                null,
                versionId,
                recordedAt,
                Map.of(problems.getFirst().id(), "key:route-fallback-" + practiceId));
    }

    /** The row of a practice with this name. */
    static SealedBoardCheck named(SealedBoardCheck row, String practiceName) {
        return new SealedBoardCheck(
                row.check(), practiceName, row.versionId(), row.recordedAt(), row.problemIdentities());
    }

    /** The row with these quotes as its citations: each problem's, and the check's own. */
    static SealedBoardCheck citing(SealedBoardCheck row, String... quotes) {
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
        var was = row.check().candidate();
        var problems = row.check().problems().stream()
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
        var candidate = new CheckCandidate(
                was.practiceId(),
                was.practiceVersionId(),
                was.itemId(),
                was.revision(),
                was.about(),
                was.outcome(),
                was.summary(),
                was.explanation(),
                new CheckEvidence(citations, null, null, List.of()),
                was.example(),
                was.facts(),
                problems.stream().map(AdmittedProblemSnapshot::candidate).toList());
        return new SealedBoardCheck(
                new AdmittedCheckSnapshot(row.check().id(), candidate, problems),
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
