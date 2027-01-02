package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SharedWorkAiPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Permits the shared work of a workspace that has board reviews on (ADR 0165). */
@Service
@RequiredArgsConstructor
class SharedWorkAiPermissionAdapter implements SharedWorkAiPermission {
    private final WorkspaceRepository workspaces;

    // Read at each question, so an admin who turns them off stops the next claim, seal and model call.
    @Override
    public boolean permitsSharedWork(long workspaceId) {
        return workspaces.findBoardReviewsEnabled(workspaceId).orElse(false);
    }
}
