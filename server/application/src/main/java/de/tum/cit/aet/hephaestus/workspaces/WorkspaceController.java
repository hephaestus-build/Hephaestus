package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceOwner;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceNameRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspacePublicActivityRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceStatusRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
@Validated
public class WorkspaceController {

    private final WorkspaceService workspaceService;
    private final WorkspaceLifecycleService workspaceLifecycleService;
    private final WorkspaceQueryService workspaceQueryService;

    @GetMapping
    @Operation(summary = "Fetch a workspace by slug")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace returned",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    public ResponseEntity<WorkspaceDTO> getWorkspace(WorkspaceContext workspaceContext) {
        Workspace workspace = workspaceService
                .getWorkspaceBySlug(workspaceContext.slug())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceContext.slug()));
        return ResponseEntity.ok(workspaceQueryService.toWorkspaceDTO(workspace));
    }

    @PatchMapping("/name")
    @Operation(summary = "Change the workspace display name")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    public WorkspaceDTO updateWorkspaceName(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateWorkspaceNameRequestDTO request) {
        return workspaceQueryService.toWorkspaceDTO(
                workspaceService.updateName(workspaceContext, request.displayName()));
    }

    @PatchMapping("/status")
    @Operation(summary = "Update workspace lifecycle status")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace updated",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_STATUS")
    public ResponseEntity<WorkspaceDTO> updateStatus(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateWorkspaceStatusRequestDTO request) {
        Workspace workspace = workspaceLifecycleService.updateStatus(workspaceContext, request.status());
        return ResponseEntity.ok(workspaceQueryService.toWorkspaceDTO(workspace));
    }

    @PutMapping("/status/erasure")
    @Operation(
            summary = "Set the erasure date of a closed workspace",
            description = "An owner confirms that the closed workspace may be erased 30 days from now, unless the"
                    + " GitHub App is installed again on its organization first. A repeated confirmation keeps the"
                    + " first date.")
    @ApiResponse(
            responseCode = "200",
            description = "Erasure date set",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The caller has not signed in recently (problem type step-up-required), or is not an owner",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The workspace is not closed, or its deletion is running",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireWorkspaceOwner
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_STATUS")
    @RequiresRecentSignIn(refusal = "WORKSPACE_DELETION")
    public ResponseEntity<WorkspaceDTO> scheduleErasure(WorkspaceContext workspaceContext) {
        Workspace workspace = workspaceLifecycleService.scheduleErasure(workspaceContext);
        return ResponseEntity.ok(workspaceQueryService.toWorkspaceDTO(workspace));
    }

    @DeleteMapping("/status/erasure")
    @Operation(
            summary = "Cancel the erasure of a closed workspace",
            description = "An owner keeps the closed workspace. It stays closed until the GitHub App is installed again"
                    + " on its organization, or until it is deleted.")
    @ApiResponse(
            responseCode = "200",
            description = "Erasure cancelled, or no erasure date was set",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The deletion of the workspace is running",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireWorkspaceOwner
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_STATUS")
    @RecentSignInExempt(reason = "keeps a closed workspace and erases nothing; an owner can set the date again")
    public ResponseEntity<WorkspaceDTO> cancelErasure(WorkspaceContext workspaceContext) {
        Workspace workspace = workspaceLifecycleService.cancelErasure(workspaceContext);
        return ResponseEntity.ok(workspaceQueryService.toWorkspaceDTO(workspace));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @DeleteMapping
    @Operation(summary = "Permanently delete a workspace and purge its data")
    @ApiResponse(
            responseCode = "202",
            description = "The deletion started and could not finish yet. The server finishes it by itself",
            content = @Content)
    @ApiResponse(responseCode = "204", description = "Workspace purged")
    @ApiResponse(
            responseCode = "403",
            description = "The caller has not signed in recently (problem type step-up-required), or is not an owner",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequireWorkspaceOwner
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_STATUS")
    @RequiresRecentSignIn(refusal = "WORKSPACE_DELETION")
    public ResponseEntity<Void> purgeWorkspace(WorkspaceContext workspaceContext) {
        boolean purged = workspaceLifecycleService.purgeWorkspace(workspaceContext, CurrentAccount.requireId());
        return (purged ? ResponseEntity.noContent() : ResponseEntity.accepted()).build();
    }

    public record PublicActivityWorkspaceSettingsDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean enabled,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean allowSearchEngines,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether the page names contributors who have no account that chose to show."
                            + " Otherwise it only counts them.")
            boolean contributorsWithoutAccount) {
        static PublicActivityWorkspaceSettingsDTO from(Workspace workspace) {
            return new PublicActivityWorkspaceSettingsDTO(
                    Boolean.TRUE.equals(workspace.getPublicActivityEnabled()),
                    workspace.isPublicActivitySearchEngines(),
                    workspace.isPublicActivityContributorsWithoutAccount());
        }
    }

    @GetMapping("/public-activity")
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "getWorkspacePublicActivitySettings",
            summary = "Get public activity and search indexing settings")
    public PublicActivityWorkspaceSettingsDTO getWorkspacePublicActivitySettings(WorkspaceContext workspaceContext) {
        var workspace =
                workspaceService.getWorkspaceBySlug(workspaceContext.slug()).orElseThrow();
        return PublicActivityWorkspaceSettingsDTO.from(workspace);
    }

    @PatchMapping("/public-activity")
    @Operation(
            summary = "Change the supplied public activity settings",
            description = "Omitted or null fields stay unchanged. Turning the page off resets search indexing and"
                    + " the choice to name contributors without an account.")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace updated",
            content = @Content(schema = @Schema(implementation = PublicActivityWorkspaceSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_VISIBILITY")
    public ResponseEntity<PublicActivityWorkspaceSettingsDTO> updatePublicActivity(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateWorkspacePublicActivityRequestDTO request) {
        Workspace workspace = workspaceService.updatePublicActivity(
                workspaceContext,
                new PublicActivityChoice(
                        request.publicActivityEnabled(),
                        request.allowSearchEngines(),
                        request.contributorsWithoutAccount()));
        return ResponseEntity.ok(PublicActivityWorkspaceSettingsDTO.from(workspace));
    }

    @PatchMapping("/features")
    @Operation(summary = "Update workspace feature flags")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace updated",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    public ResponseEntity<WorkspaceDTO> updateFeatures(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateWorkspaceFeaturesRequestDTO request) {
        Workspace workspace = workspaceService.updateFeatures(workspaceContext, request);
        return ResponseEntity.ok(workspaceQueryService.toWorkspaceDTO(workspace));
    }
}
