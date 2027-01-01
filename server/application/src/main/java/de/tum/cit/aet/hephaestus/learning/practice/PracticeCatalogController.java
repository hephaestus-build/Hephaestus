package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.PracticeReleaseTargetDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.ResetPracticeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeTargetDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SetPracticeStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticeCatalogController {
    private final PracticeService practices;
    private final PracticeRemoval removal;
    private final PracticeReleaseService releases;
    private final CatalogOriginPresenter presenter;
    private final PublicApiUrls publicApiUrls;

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "listPractices")
    public List<PracticeDTO> list(
            WorkspaceContext ctx, @RequestParam(required = false) @Nullable FeedbackMode feedbackMode) {
        return presenter.presentPractices(ctx.id(), practices.listPractices(ctx, feedbackMode));
    }

    @GetMapping("/{practiceSlug}")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getPractice")
    public PracticeDTO get(WorkspaceContext ctx, @PathVariable String practiceSlug) {
        return presenter.present(ctx.id(), practices.getPractice(ctx, practiceSlug));
    }

    @PostMapping
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "createPractice")
    @ApiResponse(responseCode = "201", description = "Practice created")
    public ResponseEntity<PracticeDTO> create(
            WorkspaceContext ctx, @RequestBody @Valid CreatePracticeRequestDTO input) {
        var created = practices.createPractice(ctx, input, PracticeState.ACTIVE);
        return ResponseEntity.created(publicApiUrls.uri(
                        "/workspaces/{workspaceSlug}/practices/{slug}", ctx.slug(), created.getSlug()))
                .body(presenter.present(ctx.id(), created));
    }

    @PatchMapping("/{practiceSlug}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "updatePractice")
    public PracticeDTO update(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid UpdatePracticeRequestDTO input) {
        return presenter.present(ctx.id(), practices.updatePractice(ctx, practiceSlug, input));
    }

    @PatchMapping("/{practiceSlug}/state")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "setPracticeState",
            summary = "Stop or resume a practice",
            description = "A stopped practice starts no review and sends no feedback. It keeps its version, results,"
                    + " feedback mode and group. A resume starts nothing by itself: a review that was"
                    + " queued before the stop leaves the practice out, and feedback that waited is not sent.")
    public PracticeDTO setState(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid SetPracticeStateRequestDTO input) {
        return presenter.present(ctx.id(), practices.setState(ctx, practiceSlug, input.state()));
    }

    @RecentSignInExempt(reason = "a workspace admin can add the practice again from the catalog")
    @DeleteMapping("/{practiceSlug}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "deletePractice")
    @ApiResponse(responseCode = "204", description = "Practice deleted")
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        removal.deletePractice(ctx, practiceSlug, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{practiceSlug}/versions")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "listPracticeVersions")
    public List<PracticeVersionDTO> history(WorkspaceContext ctx, @PathVariable String practiceSlug) {
        return presenter.history(practices.getPractice(ctx, practiceSlug));
    }

    @RecentSignInExempt(
            reason = "returns the practice to the catalog version, which a workspace admin can customize again")
    @DeleteMapping("/{practiceSlug}/catalog-customization")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "resetPracticeToCatalog")
    @ApiResponse(responseCode = "200", description = "The practice with the catalog version in use")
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
    public PracticeDTO reset(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @RequestParam @Pattern(regexp = PracticeTargetDTO.ID) String expectedVersionId,
            @Valid @RequestBody(required = false) @Nullable ResetPracticeRequestDTO answer) {
        return presenter.present(
                ctx.id(),
                releases.reset(
                        ctx,
                        new PracticeReleaseTargetDTO(
                                practiceSlug,
                                expectedVersionId,
                                answer == null ? null : answer.expectation(),
                                answer == null ? null : answer.reason()),
                        ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch),
                        Channel.WEB));
    }
}
