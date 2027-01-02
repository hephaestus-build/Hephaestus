package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.AcceptPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.PreviewPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeTargetDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/releases")
@Tag(name = "Practice Catalog", description = "Review catalog changes before they affect a workspace")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticeReleaseController {

    private final PracticeReleaseService releases;
    private final CatalogOriginPresenter presenter;

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "List pending practice releases", operationId = "listPracticeReleases")
    public ResponseEntity<List<PracticeReleaseProposalDTO>> list(
            WorkspaceContext ctx, @RequestParam(defaultValue = "false") boolean includeDeclined) {
        return ResponseEntity.ok(releases.list(ctx, includeDeclined));
    }

    @GetMapping("/{slug}")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "Compare the adopted, current, and offered practice", operationId = "getPracticeRelease")
    public ResponseEntity<PracticeReleaseProposalDTO> get(
            WorkspaceContext ctx,
            @PathVariable String slug,
            @RequestParam(defaultValue = "false") boolean includeDeclined) {
        return response(releases.get(ctx, slug, includeDeclined));
    }

    @PostMapping("/{slug}/preview")
    @RecentSignInExempt(reason = "A preview saves no changes.")
    @AuditExempt(reason = "A preview saves no changes.")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "Preview the selected catalog fields and workflow", operationId = "previewPracticeRelease")
    @ApiResponse(responseCode = "200", description = "The selected fields and workflow with the tag for this preview")
    @ApiResponse(
            responseCode = "400",
            description = "Check the selected fields, versions and required answers.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The current version changed. See conflicts for each affected practice.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The selected check cannot be used. See label.code and practiceSlug.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PracticeReleaseProposalDTO> preview(
            WorkspaceContext ctx,
            @PathVariable String slug,
            @Valid @RequestBody PreviewPracticeReleaseRequestDTO request) {
        return response(releases.preview(ctx, slug, request));
    }

    private static ResponseEntity<PracticeReleaseProposalDTO> response(PracticeReleaseProposalDTO proposal) {
        return ResponseEntity.ok()
                .eTag(EntityTagPrecondition.format(proposal.etag()))
                .body(proposal);
    }

    @PutMapping("/{slug}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(summary = "Accept selected fields from a practice release", operationId = "acceptPracticeRelease")
    @ApiResponse(responseCode = "200", description = "The updated practices in the order of the request")
    @ApiResponse(
            responseCode = "400",
            description = "Check the selected fields, versions and required answers.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The current version changed. See conflicts for each affected practice.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The offer or the selection changed. Request a new preview.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The selected check cannot be used. See label.code and practiceSlug.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "Send the preview tag in If-Match.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<PracticeDTO>> accept(
            WorkspaceContext ctx,
            @PathVariable String slug,
            @Parameter(required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable
                    String ifMatch,
            @Valid @RequestBody AcceptPracticeReleaseRequestDTO request) {
        var accepted = releases.accept(ctx, slug, precondition(ifMatch), request, Channel.WEB);
        return ResponseEntity.ok(presenter.presentPractices(ctx.id(), accepted));
    }

    @RecentSignInExempt(reason = "a workspace admin can still take the release later")
    @DeleteMapping("/{slug}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(summary = "Decline this version of a practice release", operationId = "declinePracticeRelease")
    @ApiResponse(responseCode = "204", description = "The offered version was declined")
    @ApiResponse(
            responseCode = "400",
            description = "Check the selected fields, versions and required answers.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The current version changed. See conflicts for each affected practice.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "412",
            description = "The offer or the selection changed. Request a new preview.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "428",
            description = "Send the preview tag in If-Match.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> decline(
            WorkspaceContext ctx,
            @PathVariable String slug,
            @Parameter(required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) @Nullable
                    String ifMatch,
            @RequestParam @Pattern(regexp = PracticeTargetDTO.ID) String expectedVersionId) {
        releases.decline(ctx, slug, precondition(ifMatch), expectedVersionId);
        return ResponseEntity.noContent().build();
    }

    private static @Nullable EntityTagPrecondition precondition(@Nullable String ifMatch) {
        return ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch);
    }
}
