package de.tum.cit.aet.hephaestus.practices.settings;

import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class StoredReviewDefaults implements WorkspaceReviewDefaultsProvider {

    private final WorkspaceQueries workspaces;

    @Override
    public WorkspaceReviewDefaults forWorkspace(Long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace ->
                        WorkspaceReviewDefaults.of(workspace.defaultFeedbackMode(), workspace.workCopyEnabled()))
                .orElse(WorkspaceReviewDefaults.UNSET);
    }

    @Override
    public @Nullable FeedbackMode rawDefaultFeedbackMode(Long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(ReviewWorkspace::defaultFeedbackMode)
                .map(FeedbackMode::valueOf)
                .orElse(null);
    }
}
