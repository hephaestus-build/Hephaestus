package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeStateRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeFileCheckRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/** Draft practices and versions to try: workspace admins only (ADR 0118 decisions 7 and 10). */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-drafts")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class PracticeDraftController {
    private final PracticeDraftService drafts;
    private final PracticeService practices;

    @GetMapping("/proposals")
    @Operation(operationId = "listPracticeProposals", summary = "Review draft practices and proposed definitions")
    public List<PracticeProposalDTO> proposals(WorkspaceContext ctx) {
        return drafts.proposals(ctx);
    }

    @RecentSignInExempt(reason = "the version and its trials stay, and saving the same definition brings it back")
    @DeleteMapping("/proposals/{versionId}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "dismissPracticeProposal",
            summary = "Dismiss a proposal for a practice in use",
            description = "The proposal leaves the list for every admin. Its version and its trials stay. Saving the"
                    + " same definition again brings it back.")
    @ApiResponse(responseCode = "204", description = "The proposal is not in the list")
    public ResponseEntity<Void> dismissProposal(
            WorkspaceContext ctx,
            @Parameter(schema = @Schema(type = "string", pattern = "^[1-9][0-9]*$", maxLength = 19)) @PathVariable
                    long versionId) {
        drafts.dismissProposal(ctx, versionId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{practiceSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "savePracticeDraft",
            summary = "Save a practice folder to try",
            description = "A slug that the workspace lacks becomes a draft practice. A draft takes the folder as its"
                    + " next version. A practice in use keeps its current version, and the folder becomes a version"
                    + " beside it to try. Nobody is reviewed, and no model is called.")
    public PracticeDraftDTO save(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid PracticeFileCheckRequestDTO request) {
        return drafts.save(ctx, practiceSlug, request.files());
    }

    @PatchMapping("/{practiceSlug}/state")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "activatePracticeDraft",
            summary = "Put a draft practice in use",
            description = "The practice starts in feedback mode Off.")
    @ApiResponse(responseCode = "204", description = "The practice is in use")
    public ResponseEntity<Void> activate(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid ChangePracticeStateRequestDTO request) {
        if (request.state() != PracticeState.ACTIVE)
            throw new InvalidInputException("A draft practice can only be put in use.");
        drafts.activate(ctx, practiceSlug, request.expectedVersionId());
        return ResponseEntity.noContent().build();
    }

    @RecentSignInExempt(reason = "a draft practice has no observation, so deleting it loses no history")
    @DeleteMapping("/{practiceSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "deletePracticeDraft", summary = "Delete a draft practice and its trials")
    @ApiResponse(responseCode = "204", description = "The draft practice is deleted")
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        practices.deleteDraft(ctx, practiceSlug, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch));
        return ResponseEntity.noContent().build();
    }
}
