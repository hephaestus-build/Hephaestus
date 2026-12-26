package de.tum.cit.aet.hephaestus.calibration.adapter;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials.Tried;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews.TrialRun;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;

/** The one rule of "tried" (ADR 0118, amendment of 2026-12-24), as plain values. */
final class TriedQuestions {
    private TriedQuestions() {}

    /** @param sameQuestion for each version, the versions that ask the same question */
    static Map<Long, Tried> of(Map<Long, Set<Long>> sameQuestion, Collection<TrialRun> runs, long readerId) {
        return sameQuestion.entrySet().stream()
                .collect(toUnmodifiableMap(
                        Map.Entry::getKey,
                        version -> tried(
                                runs.stream()
                                        .filter(run -> version.getValue().contains(run.versionId()))
                                        .toList(),
                                readerId)));
    }

    private static Tried tried(Collection<TrialRun> runs, long readerId) {
        var best = runs.stream()
                .map(TriedQuestions::stateOf)
                .max(Comparator.naturalOrder())
                .orElse(PracticeTrialState.NOT_TRIED);
        var own = runs.stream()
                .filter(run -> run.requestedById() != null && run.requestedById() == readerId)
                .filter(run -> stateOf(run) == best)
                .max(Comparator.comparing(TrialRun::createdAt).thenComparing(TrialRun::reviewId))
                .map(TrialRun::reviewId)
                .orElse(null);
        return new Tried(best, own);
    }

    /**
     * Admission closes a trial as COMPLETE only when it accepted the answer; a refused one ends as PARTIAL. A practice
     * that ended without a candidate is not DONE, also in a complete trial.
     */
    private static PracticeTrialState stateOf(TrialRun run) {
        if (!run.status().isTerminal()) return PracticeTrialState.RUNNING;
        return run.status() == ReviewStatus.COMPLETE && run.practiceStatus() == ReviewPracticeStatus.DONE
                ? PracticeTrialState.ANSWERED
                : PracticeTrialState.NO_ANSWER;
    }
}
