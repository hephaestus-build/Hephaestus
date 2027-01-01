package de.tum.cit.aet.hephaestus.context.connections.notices;

import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/notices")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Workspace notices", description = "Problems that need a workspace admin")
public class WorkspaceNoticeController {
    private final WorkspaceNoticesPurgeContributor notices;

    @GetMapping
    @Operation(summary = "List workspace notices, with open problems first")
    @ApiResponse(responseCode = "200", description = "The latest notice for each tool and cause")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<WorkspaceNoticeDTO>> listWorkspaceNotices(WorkspaceContext workspace) {
        return ResponseEntity.ok(notices.list(workspace.id()));
    }
}
