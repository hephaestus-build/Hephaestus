package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/overview")
@RequiredArgsConstructor
@Tag(name = "Workspace overview")
public class WorkspaceOverviewController {

    private final WorkspaceOverviewService overview;

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getWorkspaceOverview", summary = "Read the workspace overview")
    public WorkspaceOverviewDTO getWorkspaceOverview(WorkspaceContext workspace) {
        return overview.overview(workspace, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/attention")
    @PreAuthorize("@workspaceSecure.isAdmin()")
    @Operation(operationId = "getWorkspaceOverviewAttention", summary = "Check if a workspace needs an admin")
    public boolean getWorkspaceOverviewAttention(WorkspaceContext workspace) {
        return overview.needsAttention(
                workspace, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
