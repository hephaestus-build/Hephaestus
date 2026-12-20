package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Where a sealed team review leaves the team a real choice (RV3 V50; TEAM-MENTOR § 11 rule 1). The mentor may prompt
 * at most one of these. Most reviews have none, and then nothing is prompted.
 */
public final class TeamChoices {
    private static final Set<ResultOutcome> OPEN = Set.of(ResultOutcome.NOT_MET, ResultOutcome.COULD_NOT_DETERMINE);

    private TeamChoices() {}

    /**
     * A problem that leaves a choice. The practice and the identity come from the sealed rows, never from the model
     * (V50a): the store admits the choice only for a problem of the team's own result.
     */
    public record Candidate(UUID problemId, UUID resultId, long practiceId, String problemIdentity) {
        @Override
        public String toString() {
            return "TeamChoices.Candidate[problemId=" + problemId + "]";
        }
    }

    /**
     * An earlier choice point of the team on the item. The store keeps its practice and identity after a redaction
     * and after the problem goes, so an earlier prompt still blocks a second one (V50b).
     */
    public record Earlier(long practiceId, String problemIdentity) {}

    /**
     * The problems of the review's own results that are not met or undetermined and say a next step, that no current
     * decision is on and that no earlier choice point named. Identity matches only within one practice of the item.
     */
    public static List<Candidate> of(TeamSealPacket packet, Collection<Earlier> earlier) {
        // Every current decision blocks, also one whose version ended: the team chose on that problem.
        var decided = packet.decisions().stream()
                .map(decision -> new Earlier(decision.practiceId(), decision.problemIdentity()))
                .collect(Collectors.toSet());
        var blocked = Set.copyOf(earlier);
        var candidates = new ArrayList<Candidate>();
        for (var read : packet.results()) {
            if (read.earlier()) continue;
            var result = read.row().result();
            long practiceId = result.candidate().practiceId();
            if (!OPEN.contains(result.candidate().outcome())) continue;
            for (var problem : result.problems()) {
                var nextStep = problem.candidate().nextStep();
                var identity = read.row().problemIdentities().get(problem.id());
                if (nextStep == null || nextStep.isBlank() || identity == null) continue;
                var key = new Earlier(practiceId, identity);
                if (decided.contains(key) || blocked.contains(key)) continue;
                candidates.add(new Candidate(problem.id(), result.id(), practiceId, identity));
            }
        }
        return List.copyOf(candidates);
    }
}
