package de.tum.cit.aet.hephaestus.learning.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.dto.FeedbackModeRollupDTO;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaultsProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackModeRollupService {
    private final PracticeRepository practices;
    private final WorkspaceReviewDefaultsProvider defaults;

    @Transactional(readOnly = true)
    public FeedbackModeRollupDTO rollup(Long workspaceId) {
        FeedbackMode workspace = defaults.rawDefaultFeedbackMode(workspaceId);
        int off = 0;
        int onRequest = 0;
        int automatic = 0;
        int automaticWorkCopyOff = 0;
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        for (var practice : practices.findByWorkspaceId(workspaceId)) {
            switch (FeedbackModeResolver.effectiveModeOf(practice, workspace)) {
                case OFF -> off++;
                case ON_REQUEST -> onRequest++;
                case AUTOMATIC -> {
                    if (FeedbackModeResolver.workCopyOn(practice, workspace, workspaceWorkCopy)) {
                        automatic++;
                    } else {
                        automaticWorkCopyOff++;
                    }
                }
            }
        }
        return new FeedbackModeRollupDTO(
                off,
                onRequest,
                automatic,
                automaticWorkCopyOff,
                workspace == null ? WorkspaceReviewDefaults.UNSET.defaultFeedbackMode() : workspace,
                workspace != null,
                workspace != null && workspaceWorkCopy);
    }
}
