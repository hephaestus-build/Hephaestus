package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkAcrossWorkspacesDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.WorkInWorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspace.spi.MemberWorkspaces;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Asks each workspace of the account about one piece of work, one after the other. The account's own memberships
 * bound the loop, and each workspace is asked in its own context, with its own authorization check
 * ({@link OwnWorkInWorkspace}). The context is cleared before the next workspace is asked, so no read ever runs in
 * two workspaces at once.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkAcrossWorkspacesService {

    private static final Logger log = LoggerFactory.getLogger(WorkAcrossWorkspacesService.class);

    private final MemberWorkspaces memberWorkspaces;
    private final OwnWorkInWorkspace ownWork;

    public WorkAcrossWorkspacesDTO resolve(long accountId, String url) {
        ReviewContextService.requireAddress(url);
        var found = new ArrayList<WorkInWorkspaceDTO>();
        for (var workspace : memberWorkspaces.activeScmWorkspaces(accountId)) {
            WorkspaceContextHolder.setContext(workspace);
            try {
                found.add(ownWork.read(workspace, url));
            } catch (EntityNotFoundException | AccessDeniedException notHere) {
                // Not work this workspace monitors, or a membership that ended a moment ago: both read as absent.
                log.debug("Skipped workspace for work lookup: reason=absent, workspaceId={}", workspace.id());
            } finally {
                WorkspaceContextHolder.clearContext();
            }
        }
        return new WorkAcrossWorkspacesDTO(found);
    }
}
