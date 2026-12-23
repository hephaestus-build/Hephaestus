package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupAdminService;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupDTO;
import de.tum.cit.aet.hephaestus.connections.cleanup.ReleaseProviderResourceCleanupRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/provider-resource-cleanup")
@RequireAtLeastWorkspaceAdmin
public class ProviderResourceCleanupController {
    private final ProviderResourceCleanupList cleanups;
    private final ProviderResourceCleanupAdminService operations;

    public ProviderResourceCleanupController(
            ProviderResourceCleanupList cleanups, ProviderResourceCleanupAdminService operations) {
        this.cleanups = cleanups;
        this.operations = operations;
    }

    @GetMapping
    @Operation(operationId = "listConnectionProviderResourceCleanups")
    @ApiResponse(
            responseCode = "200",
            description = "A page of the provider resources of this connection that wait for cleanup")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public OffsetPageDTO<ProviderResourceCleanupDTO> list(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return cleanups.ofConnection(workspace.id(), connectionId, page, size);
    }

    @PostMapping("/{cleanupId}/release")
    @RequiresRecentSignIn(refusal = "PROVIDER_RESOURCE_RELEASE")
    @RequireInstanceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROVIDER_RESOURCE_RELEASE")
    @Operation(operationId = "releaseConnectionProviderResourceCleanup")
    @ApiResponse(responseCode = "204", description = "Hephaestus no longer tracks this resource at the provider")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an instance admin, or must sign in again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description =
                    "The workspace or the removal at the provider does not exist, or the account cannot open the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The confirmation does not match, or an earlier step at the provider is not finished",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> release(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable UUID cleanupId,
            @Valid @RequestBody ReleaseProviderResourceCleanupRequestDTO confirmation) {
        operations.release(workspace.id(), connectionId, cleanupId, confirmation);
        return ResponseEntity.noContent().build();
    }
}
