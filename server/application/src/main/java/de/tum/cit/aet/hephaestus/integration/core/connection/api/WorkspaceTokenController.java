package de.tum.cit.aet.hephaestus.integration.core.connection.api;

import de.tum.cit.aet.hephaestus.core.AuditLedger;
import de.tum.cit.aet.hephaestus.core.Audited;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.core.connection.PatWorkspaceService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspace.dto.UpdateWorkspaceTokenRequestDTO;
import de.tum.cit.aet.hephaestus.workspace.dto.WorkspaceDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Replaces the personal access token of a team workspace's GitHub or GitLab connection. */
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
@Validated
@Tag(name = "workspace")
public class WorkspaceTokenController {

    private final PatWorkspaceService patWorkspaceService;
    private final WorkspaceQueryService workspaceQueryService;

    @PatchMapping("/token")
    @Operation(summary = "Update the workspace Personal Access Token")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace updated",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_TOKEN")
    public ResponseEntity<WorkspaceDTO> updateToken(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateWorkspaceTokenRequestDTO request) {
        patWorkspaceService.replaceToken(workspaceContext.id(), workspaceContext.slug(), request.personalAccessToken());
        return ResponseEntity.ok(workspaceQueryService
                .findWorkspaceDTO(workspaceContext.id(), workspaceContext.slug())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceContext.slug())));
    }
}
