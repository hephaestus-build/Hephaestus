package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeTargetDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeWorkflowDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UsePracticeVersionsRequestDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinitionOptionsService;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeDefinitionOptionsDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** What can check a practice, what checks it, and the use of its published versions. {@link PracticeDraftController} saves and publishes. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticeWorkflowController {
    private final PracticeWorkflowReads workflows;
    private final PracticeChanges changes;
    private final PracticeDraftService drafts;
    private final CatalogOriginPresenter presenter;
    private final PracticeDefinitionOptionsService options;

    @GetMapping("/definition-options")
    @RequireAtLeastWorkspaceAdmin
    @Tag(name = "practice-catalog")
    @Operation(operationId = "getPracticeDefinitionOptions")
    public PracticeDefinitionOptionsDTO options(WorkspaceContext ctx) {
        return options.options(ctx.id());
    }

    @GetMapping("/{practiceSlug}/workflow")
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "getPracticeWorkflow",
            summary = "Read what checks a practice, and the change that waits",
            description = "A draft practice too. targets lists this practice and those that share a workflow package"
                    + " with it, also the ones that a change cannot reach.")
    public PracticeWorkflowDTO workflow(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @Parameter(description = "The version to look at. Without it, the newest one that was never in use")
                    @RequestParam(required = false)
                    @Pattern(regexp = PracticeTargetDTO.ID)
                    @Nullable
                    String versionId) {
        return workflows.read(ctx, practiceSlug, versionId == null ? null : Long.valueOf(versionId));
    }

    @PostMapping("/{practiceSlug}/use")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "putPracticeVersionsInUse",
            summary = "Use published versions",
            description = "Reviews that start from now on use these versions. A version that was in use before can come"
                    + " back. A draft practice comes into use in feedback mode Off. Either all versions come into use,"
                    + " or none. The same request again gives the same answer.")
    @ApiResponse(responseCode = "200", description = "The practices in the order of the request")
    @ApiResponse(
            responseCode = "409",
            description =
                    "Somebody changed a practice after it was read. conflicts names each one, and nothing was written",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "A version cannot be used. label.code names the reason, and practiceSlug the practice",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<PracticeDTO> use(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid UsePracticeVersionsRequestDTO request) {
        drafts.requirePractice(ctx, practiceSlug);
        var used = changes.use(
                ctx,
                request.targets().stream()
                        .map(target -> new PracticeChanges.Target(
                                target.practiceSlug(),
                                Long.parseLong(target.expectedVersionId()),
                                Long.parseLong(target.versionId())))
                        .toList());
        return presenter.presentPractices(ctx.id(), used);
    }
}
