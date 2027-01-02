package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberWorkspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.history.dto.WorkAcrossWorkspacesDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.WorkInWorkspaceDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.WorkInWorkspaceDTO.WorkspaceRefDTO;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Asks each workspace of the account about one piece of work, one after the other. The account's own memberships
 * bound the loop, and each workspace is asked in its own context, with its own authorization check
 * ({@link OwnWorkInWorkspace}). The context is cleared before the next workspace is asked, so no read ever runs in
 * two workspaces at once. A workspace that cannot be asked is named as unavailable and does not stop the others.
 */
@Service
@ConditionalOnServerRole
public class WorkAcrossWorkspacesService {

    private static final Logger log = LoggerFactory.getLogger(WorkAcrossWorkspacesService.class);

    private final MemberWorkspaces memberWorkspaces;
    private final OwnWorkInWorkspace ownWork;
    private final ReviewContextService contexts;
    private final Counter workspaceFailures;

    WorkAcrossWorkspacesService(
            MemberWorkspaces memberWorkspaces,
            OwnWorkInWorkspace ownWork,
            ReviewContextService contexts,
            MeterRegistry meters) {
        this.memberWorkspaces = memberWorkspaces;
        this.ownWork = ownWork;
        this.contexts = contexts;
        this.workspaceFailures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "workspace");
    }

    public WorkAcrossWorkspacesDTO resolve(long accountId, String url) {
        contexts.requireAddress(url);
        var found = new ArrayList<WorkInWorkspaceDTO>();
        var unavailable = new ArrayList<WorkspaceRefDTO>();
        for (var workspace : memberWorkspaces.activeScmWorkspaces(accountId)) {
            WorkspaceContextHolder.setContext(workspace);
            try {
                OrganizationJobs.workspace(workspace.id())
                        .run(() -> ownWork.read(workspace, url).ifPresent(found::add));
            } catch (ItemCaptureException failure) {
                // The problem of the connection has its own signal. This answer only repeats it on each page.
                if (failure.code() != ItemCaptureCode.SOURCE_NOT_READY) count(workspace, failure);
                unavailable.add(OwnWorkInWorkspace.ref(workspace));
            } catch (RuntimeException failure) {
                count(workspace, failure);
                unavailable.add(OwnWorkInWorkspace.ref(workspace));
            } finally {
                WorkspaceContextHolder.clearContext();
            }
        }
        return new WorkAcrossWorkspacesDTO(found, unavailable);
    }

    private void count(WorkspaceContext workspace, RuntimeException failure) {
        workspaceFailures.increment();
        log.atWarn()
                .addKeyValue("event.name", "work.lookup.failed")
                .addKeyValue("workspace.id", workspace.id())
                .addKeyValue("work.lookup.part", "workspace")
                .addKeyValue("error.type", failure.getClass().getName())
                .setCause(failure)
                .log("Could not ask a workspace about a piece of work");
    }
}
