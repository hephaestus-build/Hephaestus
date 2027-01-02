package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewScopePreviewDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.UpdateReviewSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/review-settings")
@Tag(name = "Review Settings", description = "Workspace-scoped review settings")
@RequiredArgsConstructor
@Validated
public class ReviewSettingsController {

    private final ReviewSettingsService settingsService;

    @GetMapping
    @Operation(operationId = "getReviewSettings", summary = "Get the workspace's review settings")
    @ApiResponse(
            responseCode = "200",
            description = "Policy returned",
            content = @Content(schema = @Schema(implementation = ReviewSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<ReviewSettingsDTO> getReviewSettings(WorkspaceContext workspaceContext) {
        return response(settingsService.getSettings(workspaceContext));
    }

    @PostMapping("/scope-preview")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "computes a read-only coverage preview; stores no configuration")
    @Operation(operationId = "previewReviewScope")
    public PracticeReviewScopePreviewDTO previewCoverage(
            WorkspaceContext workspaceContext, @Valid @RequestBody WorkspaceReviewScopeDTO proposed) {
        return settingsService.previewCoverage(workspaceContext, proposed);
    }

    @PatchMapping
    @Operation(summary = "Update the workspace's review settings")
    @ApiResponse(
            responseCode = "200",
            description = "Policy updated",
            content = @Content(schema = @Schema(implementation = ReviewSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_REVIEW_SETTINGS")
    public ResponseEntity<ReviewSettingsDTO> updateReviewSettings(
            WorkspaceContext workspaceContext,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdateReviewSettingsRequestDTO request) {
        return response(settingsService.update(
                workspaceContext, request, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<ReviewSettingsDTO> response(ReviewSettingsDTO settings) {
        return ResponseEntity.ok().eTag(settings.etag()).body(settings);
    }
}
