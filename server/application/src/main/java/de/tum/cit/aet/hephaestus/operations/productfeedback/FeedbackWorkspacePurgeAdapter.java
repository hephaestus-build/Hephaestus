package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackWorkspacePurgeAdapter implements WorkspacePurgeContributor {
    private final ReportDeletion reports;

    @Override
    @Transactional
    public void deleteWorkspaceData(Long workspaceId) {
        reports.ofWorkspace(workspaceId);
    }
}
