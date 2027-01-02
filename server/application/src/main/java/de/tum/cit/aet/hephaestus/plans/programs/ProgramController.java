package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRequests.CreateProgramRequestDTO;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRequests.SaveProgramDraftRequestDTO;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRequests.SetProgramAudienceRequestDTO;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRequests.SetProgramContactRequestDTO;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRequests.SetProgramStatusRequestDTO;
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

/** Programs of a workspace, for its admins (ADR 0196). No route here writes to a person. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/plans/programs")
@Tag(name = "Plans", description = "What people work toward, and when Hephaestus may write first about it")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
class ProgramController {
    private final Programs programs;
    private final ProgramReads reads;

    @GetMapping
    @Operation(operationId = "listPrograms", summary = "List programs of the workspace")
    @ApiResponse(responseCode = "200", description = "The programs, the one changed last first")
    List<ProgramSummaryDTO> listPrograms(WorkspaceContext workspace) {
        return reads.list(workspace.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "createProgram",
            summary = "Create a program as a draft",
            description = "The draft can have problems. Only the admins of the workspace see it.")
    @ApiResponse(responseCode = "201", description = "The new program")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The draft has a field or a value that a program does not have, the draft is too long, or the workspace has 100 plans",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    ProgramDTO createProgram(WorkspaceContext workspace, @Valid @RequestBody CreateProgramRequestDTO request) {
        return programs.create(
                workspace.id(), request.draft(), PersonAct.fromPrincipal().requireSelf());
    }

    @GetMapping("/{programId}")
    @Operation(operationId = "getProgram", summary = "Read a program with its draft and its problems")
    @ApiResponse(responseCode = "200", description = "The program")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ProgramDTO getProgram(WorkspaceContext workspace, @PathVariable UUID programId) {
        return reads.get(workspace.id(), programId);
    }

    @PutMapping("/{programId}/draft")
    @Operation(
            operationId = "saveProgramDraft",
            summary = "Save the draft of a program",
            description = "The draft can have problems. People keep the published version until you publish the draft.")
    @ApiResponse(responseCode = "200", description = "The program with the saved draft")
    @ApiResponse(
            responseCode = "400",
            description = "The draft has a field or a value that a program does not have, or the draft is too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    ProgramDTO saveProgramDraft(
            WorkspaceContext workspace,
            @PathVariable UUID programId,
            @Valid @RequestBody SaveProgramDraftRequestDTO request) {
        return programs.saveDraft(
                workspace.id(),
                programId,
                request.revision(),
                request.draft(),
                PersonAct.fromPrincipal().requireSelf());
    }

    @GetMapping("/{programId}/preview")
    @Operation(
            operationId = "previewProgram",
            summary = "Preview what the draft of a program would do",
            description = "Shows when Hephaestus would write to four invented people, and when it would stay silent and"
                    + " why. It reads no person and calls no model.")
    @ApiResponse(responseCode = "200", description = "The preview, or the problems of the draft")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ProgramPreviewDTO previewProgram(WorkspaceContext workspace, @PathVariable UUID programId) {
        return reads.preview(workspace.id(), programId);
    }

    @PatchMapping("/{programId}/status")
    @Operation(
            operationId = "setProgramStatus",
            summary = "Publish or withdraw a program",
            description =
                    "PUBLISHED makes the draft the version that people see. If the program is published already and the"
                            + " draft changed, the draft becomes the next version. WITHDRAWN shows the program to nobody until you"
                            + " publish it again, and changes nothing if the program is not published. Neither writes to anybody.")
    @ApiResponse(responseCode = "200", description = "The program with its new status")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The draft has problems, the program is for named people and names nobody, or the status is DRAFT",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    ProgramDTO setProgramStatus(
            WorkspaceContext workspace,
            @PathVariable UUID programId,
            @Valid @RequestBody SetProgramStatusRequestDTO request) {
        return switch (request.status()) {
            case PUBLISHED ->
                programs.publish(
                        workspace.id(),
                        programId,
                        request.revision(),
                        PersonAct.fromPrincipal().requireSelf());
            case WITHDRAWN -> programs.withdraw(workspace.id(), programId, request.revision());
            case DRAFT -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use PUBLISHED or WITHDRAWN.");
        };
    }

    @PutMapping("/{programId}/audience")
    @Operation(
            operationId = "setProgramAudience",
            summary = "Choose who a program is for",
            description =
                    "Belongs to the program and not to the draft: a change counts at once, also while the program is"
                            + " published. The list replaces the earlier one. A person who leaves the workspace leaves the"
                            + " list, and does not come back to it by themself.")
    @ApiResponse(responseCode = "200", description = "The program with its new audience")
    @ApiResponse(
            responseCode = "400",
            description =
                    "Somebody on the list is not a current member of the workspace, the list does not fit the audience, or the program is published and the list is empty",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    ProgramDTO setProgramAudience(
            WorkspaceContext workspace,
            @PathVariable UUID programId,
            @Valid @RequestBody SetProgramAudienceRequestDTO request) {
        var accountIds = request.accountIds().stream().map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
        return programs.setAudience(workspace.id(), programId, request.revision(), request.audience(), accountIds);
    }

    @PutMapping("/{programId}/contact")
    @Operation(
            operationId = "setProgramContact",
            summary = "Choose whom people can ask about a program",
            description =
                    "Belongs to the program and not to the draft: a change counts at once, also while the program is"
                            + " published. Everybody who sees the program sees the name of the contact. While the program is"
                            + " published, the contact sees it and that you named them. They can take their name off.")
    @ApiResponse(responseCode = "200", description = "The program with its new contact")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The body names nobody, or the person is not a current member of the workspace who has signed in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    ProgramDTO setProgramContact(
            WorkspaceContext workspace,
            @PathVariable UUID programId,
            @Valid @RequestBody SetProgramContactRequestDTO request) {
        return programs.setContact(workspace.id(), programId, request.revision(), Long.parseLong(request.accountId()));
    }

    @DeleteMapping("/{programId}/contact")
    @Operation(
            operationId = "removeProgramContact",
            summary = "Take the contact off a program",
            description =
                    "Counts at once, also while the program is published. A program without a contact stays as it is.")
    @ApiResponse(responseCode = "200", description = "The program without a contact")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    @RecentSignInExempt(reason = "takes a name off one of the workspace's programs; an admin can name the person again")
    ProgramDTO removeProgramContact(
            WorkspaceContext workspace, @PathVariable UUID programId, @RequestParam long revision) {
        return programs.removeContact(workspace.id(), programId, revision);
    }

    @GetMapping("/{programId}/versions")
    @Operation(operationId = "listProgramVersions", summary = "List the published versions of a program")
    @ApiResponse(responseCode = "200", description = "The versions, the newest first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    List<ProgramVersionSummaryDTO> listProgramVersions(WorkspaceContext workspace, @PathVariable UUID programId) {
        return reads.versions(workspace.id(), programId);
    }

    @GetMapping("/{programId}/versions/{number}")
    @Operation(operationId = "getProgramVersion", summary = "Read a published version of a program")
    @ApiResponse(responseCode = "200", description = "The version. It never changes")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program, or the program has no such version",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    ProgramVersionDTO getProgramVersion(
            WorkspaceContext workspace, @PathVariable UUID programId, @PathVariable int number) {
        return reads.version(workspace.id(), programId, number);
    }

    @DeleteMapping("/{programId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "deleteProgram",
            summary = "Delete a program",
            description =
                    "Deletes the draft, every version and every name for good. Withdraw the program if you want to"
                            + " keep it.")
    @ApiResponse(responseCode = "204", description = "The program is deleted")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such program",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The program changed since this revision (problem type changed-since-shown), or another change got in the way",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROGRAM")
    @RecentSignInExempt(reason = "deletes one of the workspace's programs after a confirmation; grants no access")
    void deleteProgram(WorkspaceContext workspace, @PathVariable UUID programId, @RequestParam long revision) {
        programs.delete(workspace.id(), programId, revision);
    }
}
