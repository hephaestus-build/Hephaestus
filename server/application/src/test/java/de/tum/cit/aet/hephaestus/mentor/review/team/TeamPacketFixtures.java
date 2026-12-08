package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
                ? List.of(new AdmittedProblemSnapshot(UUID.randomUUID(), problem(summary, "Add a fallback route")))
                : List.<AdmittedProblemSnapshot>of();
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
        return new SealedTeamResult(
                new AdmittedResultSnapshot(id, candidate, problems), TEAM_ITEM, versionId, recordedAt);
    }

    /**
     * A not-met result as a real review writes one: a 120-character summary, 400-character explanations and a
     * 150-character next step.
     */
    static SealedTeamResult wordy(long practiceId, UUID versionId, Instant recordedAt) {
        String summary = "s".repeat(120);
        String explanation = "e".repeat(400);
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
                new AdmittedResultSnapshot(UUID.randomUUID(), candidate, problems), TEAM_ITEM, versionId, recordedAt);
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
