package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.WorkspaceReviewRepositories;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * The workspace's own setup, for Get started. It answers each member, as the onboarding read
 * ({@code GET /onboarding/me}) does, and only an admin or owner gets the fact. An admin route would ask for a passkey
 * step-up, and Get started shows on every page. Instance-admin elevation gives no access.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/setup")
@RequiredArgsConstructor
@Tag(name = "Workspace Setup", description = "What an admin still has to set up in a workspace")
public class WorkspaceSetupController {
    private final WorkspaceReviewRepositories reviewRepositories;

    @GetMapping
    @Operation(summary = "Whether the workspace's own setup is still open")
    @ApiResponse(responseCode = "200", description = "Whether the setup is open, for an admin or owner")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account is not a member of it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public WorkspaceSetupDTO getWorkspaceSetup(WorkspaceContext workspace) {
        boolean admin = workspace.roles().stream().anyMatch(role -> role.isAtLeast(WorkspaceRole.ADMIN));
        return new WorkspaceSetupDTO(admin ? reviewRepositories.setupOpen(workspace.id()) : null);
    }
}
