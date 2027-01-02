package de.tum.cit.aet.hephaestus.mentoring.privacy.together;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemNumberRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PersonQuietRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionPersonRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes the feedback plans of a purged workspace, whose items keep their row. The other rows of a plan go with its
 * number. A personal space goes with its own row, and its foreign keys take the plans.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PlanPurgeContributor implements WorkspaceBoundPurge {
    private final OwnerScope owners;
    private final ItemNumberRepository numbers;
    private final PersonQuietRepository quietRows;
    private final SessionPersonRepository appearances;

    @Override
    public void deleteBoundRows(long workspaceId) {
        owners.keepWorkspaceJob(workspaceId);
        numbers.deleteOf(workspaceId);
        quietRows.deleteOf(workspaceId);
        appearances.deleteOf(workspaceId);
    }
}
