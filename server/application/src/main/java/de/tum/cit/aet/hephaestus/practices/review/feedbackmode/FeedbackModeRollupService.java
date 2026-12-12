package de.tum.cit.aet.hephaestus.practices.review.feedbackmode;

import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.dto.FeedbackModeRollupDTO;
import de.tum.cit.aet.hephaestus.practices.review.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.practices.review.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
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
        int approval = 0;
        int automatic = 0;
        int automaticWorkCopyOff = 0;
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        for (var practice : practices.findByWorkspaceId(workspaceId)) {
            switch (FeedbackModeResolver.effectiveModeOf(practice, workspace)) {
                case OFF -> off++;
                case ON_REQUEST -> onRequest++;
                case APPROVE_FIRST -> approval++;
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
                approval,
                automatic,
                automaticWorkCopyOff,
                workspace == null ? WorkspaceReviewDefaults.UNSET.defaultFeedbackMode() : workspace,
                workspace != null,
                workspace != null && workspaceWorkCopy);
    }
}
