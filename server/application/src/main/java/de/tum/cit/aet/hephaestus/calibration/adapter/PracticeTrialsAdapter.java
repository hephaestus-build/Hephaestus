package de.tum.cit.aet.hephaestus.calibration.adapter;

import static java.util.stream.Collectors.toUnmodifiableSet;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.DraftErasure;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers Practices from the trial reviews that Reviews stores. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PracticeTrialsAdapter implements PracticeTrials, DraftErasure {
    private final PracticeVersions versions;
    private final TrialReviews trials;

    @Override
    public Map<Long, Tried> tried(long workspaceId, Set<Long> versionIds, long readerId) {
        var sameQuestion = versions.sameQuestion(workspaceId, versionIds);
        var asked = sameQuestion.values().stream().flatMap(Set::stream).collect(toUnmodifiableSet());
        return TriedQuestions.of(sameQuestion, trials.runs(workspaceId, asked), readerId);
    }

    @Override
    public Map<Long, String> trialTags(long workspaceId, Set<Long> practiceIds) {
        var digests = new HashMap<Long, CanonicalDigest>();
        for (var trial : trials.states(workspaceId, practiceIds)) {
            digests.computeIfAbsent(trial.practiceId(), ignored -> new CanonicalDigest())
                    .add(trial.reviewId().toString())
                    .add(trial.status().name())
                    .add(trial.practiceStatus().name());
        }
        var tags = new HashMap<Long, String>();
        digests.forEach((id, digest) -> tags.put(id, digest.hex()));
        return tags;
    }

    @Override
    public void deleteAll(long workspaceId, long practiceId) {
        trials.deleteAll(workspaceId, practiceId);
    }
}
