package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/feedback-settings")
@Tag(name = "Feedback Settings", description = "What a workspace sets for the sending of its feedback")
@RequiredArgsConstructor
public class FeedbackSettingsController {

    private final FeedbackSettingsService settings;

    @GetMapping
    @Operation(summary = "Get whether the workspace sends feedback")
    @ApiResponse(
            responseCode = "200",
            description = "Settings returned",
            content = @Content(schema = @Schema(implementation = FeedbackSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<FeedbackSettingsDTO> getFeedbackSettings(WorkspaceContext workspaceContext) {
        return response(settings.get(workspaceContext));
    }

    @PatchMapping
    @Operation(summary = "Pause or resume the sending of feedback in the workspace")
    @ApiResponse(
            responseCode = "200",
            description = "Settings updated",
            content = @Content(schema = @Schema(implementation = FeedbackSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_REVIEW_SETTINGS")
    public ResponseEntity<FeedbackSettingsDTO> updateFeedbackSettings(
            WorkspaceContext workspaceContext,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdateFeedbackSettingsRequestDTO request) {
        return response(settings.update(
                workspaceContext, request, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<FeedbackSettingsDTO> response(FeedbackSettingsDTO settings) {
        return ResponseEntity.ok().eTag(settings.etag()).body(settings);
    }
}
