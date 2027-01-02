package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanRequests.CreateMentoringPlanRequestDTO;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanRequests.SaveMentoringPlanDraftRequestDTO;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanRequests.SetMentoringPlanAudienceRequestDTO;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanRequests.SetMentoringPlanContactRequestDTO;
import de.tum.cit.aet.hephaestus.plans.definitions.MentoringPlanRequests.SetMentoringPlanStatusRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;

/** Mentoring Plans of a workspace, for its admins (ADR 0196). No route here writes to a person. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/mentoring-plans")
@Tag(name = "Plans", description = "What people work toward, and when Hephaestus may write first about it")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
class MentoringPlanController {
    private final MentoringPlans plans;
    private final MentoringPlanReads reads;

    @GetMapping
    @Operation(operationId = "listMentoringPlans", summary = "List Mentoring Plans of the workspace")
    @ApiResponse(responseCode = "200", description = "The plans, the one changed last first")
    List<MentoringPlanSummaryDTO> listMentoringPlans(WorkspaceContext workspace) {
        return reads.list(workspace.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "createMentoringPlan",
            summary = "Create a Mentoring Plan as a draft",
            description = "The draft can have problems. Only the admins of the workspace see it.")
    @ApiResponse(responseCode = "201", description = "The new plan")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The draft has a field or a value that a plan does not have, the draft is too long, or the workspace has 100 plans",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    MentoringPlanDTO createMentoringPlan(
            WorkspaceContext workspace, @Valid @RequestBody CreateMentoringPlanRequestDTO request) {
        return plans.create(workspace.id(), request.draft());
    }

    @GetMapping("/{planId}")
    @Operation(operationId = "getMentoringPlan", summary = "Read a Mentoring Plan with its draft and its problems")
    @ApiResponse(responseCode = "200", description = "The plan")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    MentoringPlanDTO getMentoringPlan(WorkspaceContext workspace, @PathVariable UUID planId) {
        return reads.get(workspace.id(), planId);
    }

    @PutMapping("/{planId}/draft")
    @Operation(
            operationId = "saveMentoringPlanDraft",
            summary = "Save the draft of a Mentoring Plan",
            description = "The draft can have problems. People keep the published version until you publish the draft.")
    @ApiResponse(responseCode = "200", description = "The plan with the saved draft")
    @ApiResponse(
            responseCode = "400",
            description = "The draft has a field or a value that a plan does not have, or the draft is too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    MentoringPlanDTO saveMentoringPlanDraft(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @Valid @RequestBody SaveMentoringPlanDraftRequestDTO request) {
        return plans.saveDraft(workspace.id(), planId, request.revision(), request.draft());
    }

    @GetMapping("/{planId}/preview")
    @Operation(
            operationId = "previewMentoringPlan",
            summary = "Preview what the draft of a Mentoring Plan would do",
            description = "Shows when Hephaestus would write to four invented people, and when it would stay silent and"
                    + " why. It reads no person and calls no model.")
    @ApiResponse(responseCode = "200", description = "The preview, or the problems of the draft")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    MentoringPlanPreviewDTO previewMentoringPlan(WorkspaceContext workspace, @PathVariable UUID planId) {
        return reads.preview(workspace.id(), planId);
    }

    @PatchMapping("/{planId}/status")
    @Operation(
            operationId = "setMentoringPlanStatus",
            summary = "Publish or withdraw a Mentoring Plan",
            description =
                    "PUBLISHED makes the draft the version that people see. If the plan is published already and the"
                            + " draft changed, the draft becomes the next version. WITHDRAWN shows the plan to nobody until you"
                            + " publish it again, and changes nothing if the plan is not published. Neither writes to anybody.")
    @ApiResponse(responseCode = "200", description = "The plan with its new status")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The draft has problems, the plan is for named people and names nobody, or the status is DRAFT",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    MentoringPlanDTO setMentoringPlanStatus(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @Valid @RequestBody SetMentoringPlanStatusRequestDTO request) {
        return switch (request.status()) {
            case PUBLISHED ->
                plans.publish(
                        workspace.id(),
                        planId,
                        request.revision(),
                        PersonAct.fromPrincipal().requireSelf());
            case WITHDRAWN -> plans.withdraw(workspace.id(), planId, request.revision());
            case DRAFT -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use PUBLISHED or WITHDRAWN.");
        };
    }

    @PutMapping("/{planId}/audience")
    @Operation(
            operationId = "setMentoringPlanAudience",
            summary = "Choose who a Mentoring Plan is for",
            description = "Belongs to the plan and not to the draft: a change counts at once, also while the plan is"
                    + " published. The list replaces the earlier one. A person who leaves the workspace leaves the"
                    + " list, and does not come back to it by themself.")
    @ApiResponse(responseCode = "200", description = "The plan with its new audience")
    @ApiResponse(
            responseCode = "400",
            description =
                    "Somebody on the list is not a current member of the workspace, the list does not fit the audience, or the plan is published and the list is empty",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    MentoringPlanDTO setMentoringPlanAudience(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @Valid @RequestBody SetMentoringPlanAudienceRequestDTO request) {
        var accountIds = request.accountIds().stream().map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
        return plans.setAudience(workspace.id(), planId, request.revision(), request.audience(), accountIds);
    }

    @PutMapping("/{planId}/contact")
    @Operation(
            operationId = "setMentoringPlanContact",
            summary = "Choose whom people can ask about a Mentoring Plan",
            description = "Belongs to the plan and not to the draft: a change counts at once, also while the plan is"
                    + " published. Everybody who sees the plan sees the name of the contact. While the plan is"
                    + " published, the contact sees it and that you named them. They can take their name off.")
    @ApiResponse(responseCode = "200", description = "The plan with its new contact")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The body names nobody, or the person is not a current member of the workspace who has signed in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    MentoringPlanDTO setMentoringPlanContact(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @Valid @RequestBody SetMentoringPlanContactRequestDTO request) {
        return plans.setContact(workspace.id(), planId, request.revision(), Long.parseLong(request.accountId()));
    }

    @DeleteMapping("/{planId}/contact")
    @Operation(
            operationId = "removeMentoringPlanContact",
            summary = "Take the contact off a Mentoring Plan",
            description = "Counts at once, also while the plan is published. A plan without a contact stays as it is.")
    @ApiResponse(responseCode = "200", description = "The plan without a contact")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    @RecentSignInExempt(reason = "takes a name off one of the workspace's plans; an admin can name the person again")
    MentoringPlanDTO removeMentoringPlanContact(
            WorkspaceContext workspace, @PathVariable UUID planId, @RequestParam long revision) {
        return plans.removeContact(workspace.id(), planId, revision);
    }

    @GetMapping("/{planId}/versions")
    @Operation(operationId = "listMentoringPlanVersions", summary = "List the published versions of a Mentoring Plan")
    @ApiResponse(responseCode = "200", description = "The versions, the newest first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    List<MentoringPlanVersionSummaryDTO> listMentoringPlanVersions(
            WorkspaceContext workspace, @PathVariable UUID planId) {
        return reads.versions(workspace.id(), planId);
    }

    @GetMapping("/{planId}/versions/{number}")
    @Operation(operationId = "getMentoringPlanVersion", summary = "Read a published version of a Mentoring Plan")
    @ApiResponse(responseCode = "200", description = "The version. It never changes")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan, or the plan has no such version",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    MentoringPlanVersionDTO getMentoringPlanVersion(
            WorkspaceContext workspace, @PathVariable UUID planId, @PathVariable int number) {
        return reads.version(workspace.id(), planId, number);
    }

    @DeleteMapping("/{planId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "deleteMentoringPlan",
            summary = "Delete a Mentoring Plan",
            description = "Deletes the draft, every version and every name for good. Withdraw the plan if you want to"
                    + " keep it.")
    @ApiResponse(responseCode = "204", description = "The plan is deleted")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such plan",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The plan changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_PLAN")
    @RecentSignInExempt(reason = "deletes one of the workspace's plans after a confirmation; grants no access")
    void deleteMentoringPlan(WorkspaceContext workspace, @PathVariable UUID planId, @RequestParam long revision) {
        plans.delete(workspace.id(), planId, revision);
    }
}
