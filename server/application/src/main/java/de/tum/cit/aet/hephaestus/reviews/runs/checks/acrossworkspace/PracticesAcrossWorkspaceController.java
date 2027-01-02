package de.tum.cit.aet.hephaestus.reviews.runs.checks.acrossworkspace;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.PracticesAcrossWorkspaceWindow;
import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto.PracticesAcrossWorkspaceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto.PracticesAcrossWorkspaceTilesDTO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Practices across the workspace, read by the calling developer: everyone, the caller included, inside a count, and
 * the caller's own figures beside the workspace's. Like the Practice profile, the route takes no user parameter.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices")
@PreAuthorize("@workspaceSecure.isMember()")
@RequiredArgsConstructor
public class PracticesAcrossWorkspaceController {
    private final PracticesAcrossWorkspaceService service;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/workspace-overview")
    @Operation(
            operationId = "getPracticeWorkspaceOverview",
            summary = "How the workspace's developers split across practice groups and practices, the reader marked",
            description = "Counts developers, never names them. The splits count every developer's current"
                    + " standing once and take no window.")
    public PracticesAcrossWorkspaceDTO overview(WorkspaceContext ws) {
        return service.read(ws);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/tiles")
    @Operation(
            operationId = "getPracticeWorkspaceTiles",
            summary = "The reader's figures over one window beside the workspace's middle half")
    public PracticesAcrossWorkspaceTilesDTO tiles(
            WorkspaceContext ws, @RequestParam PracticesAcrossWorkspaceWindow window) {
        return service.readTiles(ws, window);
    }
}
