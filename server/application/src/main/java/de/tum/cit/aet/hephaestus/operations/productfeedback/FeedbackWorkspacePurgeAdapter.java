package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class FeedbackWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final ProductFeedbackRepository feedback;
    private final IssueErasure erasure;

    @Override
    @Transactional
    public void deleteWorkspaceData(Long workspaceId) {
        erasure.ofWorkspace(workspaceId);
        feedback.deleteAllByWorkspaceId(workspaceId);
    }
}
