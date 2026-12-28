package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The Mentoring Plans that a member of the workspace sees. Instance-admin elevation gives no access. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/mentoring-plans")
@Tag(name = "Mentoring plans")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@ConditionalOnServerRole
class OwnMentoringPlanController {
    private final OwnMentoringPlans plans;

    @GetMapping
    @Operation(
            operationId = "listOwnMentoringPlans",
            summary = "List the Mentoring Plans that you see",
            description = "The published plans that are for you or that name you as the person to ask, with your own"
                    + " dates.")
    @ApiResponse(responseCode = "200", description = "The plans, the one that starts first at the top")
    List<OwnMentoringPlanDTO> listOwnMentoringPlans(WorkspaceContext workspace) {
        return plans.list(workspace.id(), PersonAct.fromPrincipal().requireSelf());
    }

    @GetMapping("/{planId}")
    @Operation(operationId = "getOwnMentoringPlan", summary = "Read a Mentoring Plan with your own dates")
    @ApiResponse(responseCode = "200", description = "The plan")
    @ApiResponse(
            responseCode = "404",
            description = "No published plan that is for you or names you",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    OwnMentoringPlanDTO getOwnMentoringPlan(WorkspaceContext workspace, @PathVariable UUID planId) {
        return plans.get(workspace.id(), planId, PersonAct.fromPrincipal().requireSelf());
    }

    @PutMapping("/{planId}/milestones/{milestone}")
    @RecentSignInExempt(reason = "A member changes their own dates of a plan; it grants no access")
    @Operation(
            operationId = "setOwnMilestone",
            summary = "Say how far you are with a milestone",
            description = "Marks the milestone as done, leaves it out or moves it some days later, for you alone. To"
                    + " take every change back, send OPEN with 0 days later. Nobody else sees your changes, and the"
                    + " plan stays as it is.")
    @ApiResponse(responseCode = "200", description = "The plan with your change")
    @ApiResponse(
            responseCode = "404",
            description = "No published plan that is for you or names you, or the plan has no such milestone",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    OwnMentoringPlanDTO setOwnMilestone(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @PathVariable @Parameter(description = "The key of the milestone") String milestone,
            @Valid @RequestBody SetOwnMilestoneRequestDTO change) {
        return plans.setMilestone(
                workspace.id(),
                planId,
                milestone,
                PersonAct.fromPrincipal().requireSelf(),
                change.status(),
                change.daysLater().intValueExact());
    }

    @DeleteMapping("/{planId}/contact")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RecentSignInExempt(reason = "A member takes their own name off a plan; it grants no access")
    @Operation(
            operationId = "leaveMentoringPlanContact",
            summary = "Take your name off a Mentoring Plan",
            description = "Nobody sees you as the person to ask any more. You keep seeing the plan only if it is for"
                    + " you.")
    @ApiResponse(
            responseCode = "204",
            description = "The plan does not name you as the person to ask. This is also the answer for a plan that"
                    + " never did, or that does not exist")
    void leaveMentoringPlanContact(WorkspaceContext workspace, @PathVariable UUID planId) {
        plans.removeOwnContact(workspace.id(), planId, PersonAct.fromPrincipal().requireSelf());
    }

    @PostMapping("/{planId}/versions/{version}/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "markOwnPlanSeen", summary = "Mark a displayed plan version as seen")
    void markSeen(WorkspaceContext workspace, @PathVariable UUID planId, @PathVariable int version) {
        plans.markSeen(
                workspace.id(), planId, version, PersonAct.fromPrincipal().requireSelf());
    }

    @PutMapping("/{planId}/milestones/{milestone}/done")
    @Operation(operationId = "completeOwnMilestone", summary = "Mark your milestone as done")
    OwnMentoringPlanDTO done(WorkspaceContext workspace, @PathVariable UUID planId, @PathVariable String milestone) {
        return plans.markDone(
                workspace.id(), planId, milestone, PersonAct.fromPrincipal().requireSelf(), null);
    }

    @DeleteMapping("/{planId}/milestones/{milestone}/done")
    @RecentSignInExempt(reason = "A member takes back their own milestone completion")
    @Operation(operationId = "undoOwnMilestoneCompletion", summary = "Take back your milestone completion")
    OwnMentoringPlanDTO undo(
            WorkspaceContext workspace,
            @PathVariable UUID planId,
            @PathVariable String milestone,
            @RequestParam Instant doneAt) {
        return plans.markDone(
                workspace.id(), planId, milestone, PersonAct.fromPrincipal().requireSelf(), doneAt);
    }
}
