package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.OrganizationReviews;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SharedWorkAiPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Both the organization and the workspace must permit board reviews (ADR 0165). */
@Service
@RequiredArgsConstructor
class SharedWorkAiPermissionAdapter implements SharedWorkAiPermission {
    private final WorkspaceRepository workspaces;
    private final OrganizationReviews reviews;

    // Read at each question, so an admin who turns them off stops the next claim, seal and model call.
    @Override
    public boolean permitsSharedWork(long workspaceId) {
        return reviews.enabled()
                && workspaces.findBoardReviewsEnabled(workspaceId).orElse(false);
    }
}
