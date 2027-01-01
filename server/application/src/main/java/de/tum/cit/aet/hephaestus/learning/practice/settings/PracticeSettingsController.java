package de.tum.cit.aet.hephaestus.learning.practice.settings;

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

/** The path is not below {@code /practices}, where every name is the slug of a practice. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-settings")
@Tag(name = "Practice Settings", description = "What a workspace sets for all its practices")
@RequiredArgsConstructor
public class PracticeSettingsController {

    private final PracticeSettingsService settings;

    @GetMapping
    @Operation(summary = "Get the workspace's default feedback mode and its switch for the copy on the work")
    @ApiResponse(
            responseCode = "200",
            description = "Settings returned",
            content = @Content(schema = @Schema(implementation = PracticeSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<PracticeSettingsDTO> getPracticeSettings(WorkspaceContext workspaceContext) {
        return response(settings.get(workspaceContext));
    }

    @PatchMapping
    @Operation(summary = "Update the workspace's default feedback mode and its switch for the copy on the work")
    @ApiResponse(
            responseCode = "200",
            description = "Settings updated",
            content = @Content(schema = @Schema(implementation = PracticeSettingsDTO.class)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_REVIEW_SETTINGS")
    public ResponseEntity<PracticeSettingsDTO> updatePracticeSettings(
            WorkspaceContext workspaceContext,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
            @Valid @RequestBody UpdatePracticeSettingsRequestDTO request) {
        return response(settings.update(
                workspaceContext, request, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }

    private static ResponseEntity<PracticeSettingsDTO> response(PracticeSettingsDTO settings) {
        return ResponseEntity.ok().eTag(settings.etag()).body(settings);
    }
}
