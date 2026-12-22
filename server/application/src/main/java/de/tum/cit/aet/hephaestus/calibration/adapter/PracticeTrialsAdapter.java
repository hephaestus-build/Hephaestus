package de.tum.cit.aet.hephaestus.calibration.adapter;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeTrials;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers Practices from the trial reviews that Reviews stores. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PracticeTrialsAdapter implements PracticeTrials {
    private final TrialReviews trials;

    @Override
    public Map<Long, FinishedTrial> finished(long workspaceId, Set<Long> versionIds, long readerId) {
        return trials.finished(workspaceId, versionIds, readerId).stream()
                .collect(toUnmodifiableMap(
                        TrialReviews.TriedVersion::versionId, tried -> new FinishedTrial(tried.requesterTrialId())));
    }

    @Override
    public boolean ranToTheEnd(long workspaceId, Set<Long> versionIds) {
        return trials.ranToTheEnd(workspaceId, versionIds);
    }

    @Override
    public void deleteAll(long workspaceId, long practiceId) {
        trials.deleteAll(workspaceId, practiceId);
    }
}
