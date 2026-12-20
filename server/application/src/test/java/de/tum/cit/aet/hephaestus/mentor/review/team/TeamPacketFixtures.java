package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Sealed rows of a team review as the reader returns them, with no database. */
final class TeamPacketFixtures {
    /** The team item whose versions the fixtures' results read. */
    static final long TEAM_ITEM = 70;

    private TeamPacketFixtures() {}

    /** A result of {@code practiceId} with one problem when it is {@code NOT_MET}. */
    static SealedTeamResult result(
            long practiceId, ResultOutcome outcome, String summary, UUID versionId, Instant recordedAt) {
        return result(UUID.randomUUID(), practiceId, outcome, summary, versionId, recordedAt);
    }

    static SealedTeamResult result(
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

    static SealedTeamResult result(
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
                null,
                outcome,
                summary,
                "Explanation of " + summary,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                new HostCoverage(true, List.of(), 1, 0, 0, List.of()),
                problems.stream().map(AdmittedProblemSnapshot::candidate).toList());
        var identities = seeded.stream().collect(Collectors.toMap(Problem::id, Problem::identity));
        return new SealedTeamResult(
                new AdmittedResultSnapshot(id, candidate, problems),
                TEAM_ITEM,
                versionId,
                recordedAt,
                identities,
                List.of());
    }

    /**
     * A not-met result as a real review writes one: a 120-character summary, 400-character explanations and a
     * 150-character next step.
     */
    static SealedTeamResult wordy(long practiceId, UUID versionId, Instant recordedAt) {
        return wordy(practiceId, versionId, recordedAt, "e".repeat(400));
    }

    /** As above, with this explanation. */
    static SealedTeamResult wordy(long practiceId, UUID versionId, Instant recordedAt, String explanation) {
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
                null,
                ResultOutcome.NOT_MET,
                summary,
                explanation,
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                new HostCoverage(true, List.of(), 1, 0, 0, List.of()),
                List.of(problem));
        return new SealedTeamResult(
                new AdmittedResultSnapshot(UUID.randomUUID(), candidate, problems),
                TEAM_ITEM,
                versionId,
                recordedAt,
                Map.of(problems.getFirst().id(), "key:route-fallback-" + practiceId),
                List.of());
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
