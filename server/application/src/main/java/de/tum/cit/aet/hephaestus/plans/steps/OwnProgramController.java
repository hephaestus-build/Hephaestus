package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

/** Programs that a member of the workspace sees. Instance-admin elevation gives no access. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/plans/programs")
@Tag(name = "Plans")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@ConditionalOnServerRole
class OwnProgramController {
    private final OwnPrograms programs;

    @GetMapping
    @Operation(
            operationId = "listOwnPrograms",
            summary = "List programs that you see",
            description = "The published programs that are for you or that name you as the person to ask, with your own"
                    + " dates.")
    @ApiResponse(responseCode = "200", description = "The programs, the one that starts first at the top")
    List<OwnProgramDTO> listOwnPrograms(WorkspaceContext workspace) {
        return programs.list(workspace.id(), PersonAct.fromPrincipal().requireSelf());
    }

    @GetMapping("/{programId}")
    @Operation(operationId = "getOwnProgram", summary = "Read a program with your own dates")
    @ApiResponse(responseCode = "200", description = "The program")
    @ApiResponse(
            responseCode = "404",
            description = "No published program that is for you or names you",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    OwnProgramDTO getOwnProgram(WorkspaceContext workspace, @PathVariable UUID programId) {
        return programs.get(workspace.id(), programId, PersonAct.fromPrincipal().requireSelf());
    }

    @PutMapping("/{programId}/steps/{step}")
    @RecentSignInExempt(reason = "A member changes their own dates of a program; it grants no access")
    @Operation(
            operationId = "setOwnStep",
            summary = "Say how far you are with a step",
            description = "Marks the step as done, leaves it out or moves it some days later, for you alone. To"
                    + " take every change back, send OPEN, not left out, with 0 days later. Nobody else sees your changes, and the"
                    + " program stays as it is.")
    @ApiResponse(responseCode = "200", description = "The program with your change")
    @ApiResponse(
            responseCode = "404",
            description = "No published program that is for you or names you, or the program has no such step",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    OwnProgramDTO setOwnStep(
            WorkspaceContext workspace,
            @PathVariable UUID programId,
            @PathVariable @Parameter(description = "The key of the step") String step,
            @Valid @RequestBody SetOwnStepRequestDTO change) {
        return programs.setStep(
                workspace.id(),
                programId,
                step,
                PersonAct.fromPrincipal().requireSelf(),
                change.status(),
                change.leftOut(),
                change.daysLater().intValueExact());
    }

    @DeleteMapping("/{programId}/contact")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RecentSignInExempt(reason = "A member takes their own name off a program; it grants no access")
    @Operation(
            operationId = "leaveProgramContact",
            summary = "Take your name off a program",
            description = "Nobody sees you as the person to ask any more. You keep seeing the program only if it is for"
                    + " you.")
    @ApiResponse(
            responseCode = "204",
            description =
                    "The program does not name you as the person to ask. This is also the answer for a program that"
                            + " never did, or that does not exist")
    void leaveProgramContact(WorkspaceContext workspace, @PathVariable UUID programId) {
        programs.removeOwnContact(
                workspace.id(), programId, PersonAct.fromPrincipal().requireSelf());
    }
}
