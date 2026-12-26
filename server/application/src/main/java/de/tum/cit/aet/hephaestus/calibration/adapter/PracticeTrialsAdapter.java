package de.tum.cit.aet.hephaestus.calibration.adapter;

import static java.util.stream.Collectors.toUnmodifiableSet;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.DraftErasure;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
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
        return trials.trialTags(workspaceId, practiceIds);
    }

    @Override
    public void deleteAll(long workspaceId, long practiceId) {
        trials.deleteAll(workspaceId, practiceId);
    }
}
