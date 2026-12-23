package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * The one sync fact that members read: an empty activity list means little while a sync runs. Jobs,
 * connections and errors stay with administrators ({@link SyncController}).
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("isAuthenticated() && @workspaceSecure.isMember()")
@RequestMapping("/sync/progress")
@Tag(name = "Sync", description = "Integration sync observability and manual controls")
public class SyncProgressController {

    private final SyncStatusService syncStatusService;

    public SyncProgressController(SyncStatusService syncStatusService) {
        this.syncStatusService = syncStatusService;
    }

    @GetMapping
    @Operation(summary = "Whether a sync is running in this workspace")
    @ApiResponse(responseCode = "200", description = "Whether a sync is running")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<WorkspaceSyncProgressDTO> getWorkspaceSyncProgress(WorkspaceContext workspace) {
        return ResponseEntity.ok(new WorkspaceSyncProgressDTO(syncStatusService.isSyncing(workspace.id())));
    }
}
