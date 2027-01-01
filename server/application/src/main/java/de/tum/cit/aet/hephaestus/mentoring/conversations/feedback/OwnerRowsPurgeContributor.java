package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes the rows of a purged workspace that belong to many people: captured work, Mentoring Plans and the kept places
 * of feedback copies. Only the owner function {@code person_row_sweep} reaches the rows of every person.
 */
@Component
@RequiredArgsConstructor
class OwnerRowsPurgeContributor implements WorkspacePurgeContributor {
    private final FeedbackCopyLocationRepository rows;

    /** After the feedback, whose delete can keep another place. */
    @Override
    public int getOrder() {
        return -60;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        rows.purgeWorkspace(workspaceId);
    }
}
