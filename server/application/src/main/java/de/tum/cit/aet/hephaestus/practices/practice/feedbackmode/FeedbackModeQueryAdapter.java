package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackModeQueryAdapter implements FeedbackModeQuery {
    private final PracticeRepository practices;
    private final WorkspaceReviewDefaultsProvider defaults;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, FeedbackPlaces> effectivePlaces(long workspaceId, Collection<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        var workspace = defaults.rawDefaultFeedbackMode(workspaceId);
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        return practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds).stream()
                .collect(Collectors.toUnmodifiableMap(Practice::getId, practice -> {
                    var mode = FeedbackModeResolver.effectiveModeOf(practice, workspace);
                    return practice.isStopped()
                            ? FeedbackPlaces.stopped(mode)
                            : FeedbackPlaces.of(
                                    mode, FeedbackModeResolver.workCopyOn(practice, workspace, workspaceWorkCopy));
                }));
    }
}
