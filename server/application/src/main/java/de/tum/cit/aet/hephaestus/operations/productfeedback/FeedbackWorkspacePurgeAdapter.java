package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class FeedbackWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final ProductFeedbackRepository feedback;
    private final CleanupRecords cleanups;

    @Override
    @Transactional
    public void deleteWorkspaceData(Long workspaceId) {
        cleanups.keepForWorkspace(workspaceId);
        feedback.deleteAllByWorkspaceId(workspaceId);
    }
}
