package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.submission.dto.SetTeamProjectWorkEndRequestDTO;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamProjectWorkEndDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A workspace admin's end of one team project's work, inside the workspace's default project end, which stays the ceiling (ADR
 * 0165, policy P4). Every route answers 404 while team mentoring is off in the workspace, and for a team project that
 * is removed or belongs to another workspace, as for one that does not exist.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/team-projects/{teamProjectId}/work-end")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
public class TeamProjectWorkEndController {

    private final TeamProjectWorkEndService workEnds;

    @GetMapping
    @Operation(operationId = "getTeamProjectWorkEnd", summary = "Read how long a team project's work is kept")
    @ApiResponse(responseCode = "200", description = "The project's end and when its work ends")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectWorkEndDTO get(WorkspaceContext workspace, @PathVariable UUID teamProjectId) {
        return workEnds.read(workspace.id(), teamProjectId);
    }

    @PutMapping
    @Operation(
            operationId = "setTeamProjectWorkEnd",
            summary = "Set the end of a team project's work",
            description = "A version submitted from now on ends at the earlier of the keep-untils of this end and of"
                    + " the workspace's default project end, or 365 days after its submission if that is earlier. A stored"
                    + " version of the project that ends after this end's keep-until moves to it. A stored end never"
                    + " moves later. After the keep period was shortened, this can shorten a stored version although"
                    + " the end date moved later. Other team projects keep their stored ends.")
    @ApiResponse(
            responseCode = "200",
            description = "The project's end is set",
            content = @Content(schema = @Schema(implementation = TeamProjectWorkEndDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The change would end submitted work earlier than planned, and confirm is absent or differs"
                    + " from the current values, which the answer carries (problem type retention-shortens), or another"
                    + " change got in the way (concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The project's end is set and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT_WORK_END")
    public TeamProjectWorkEndDTO set(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody SetTeamProjectWorkEndRequestDTO request) {
        return workEnds.set(workspace.id(), teamProjectId, request.endsOn(), request.confirm());
    }

    @DeleteMapping
    @Operation(
            operationId = "clearTeamProjectWorkEnd",
            summary = "Clear the end of a team project's work",
            description =
                    "A version submitted from now on ends at the default project end's keep-until or 365 days after its"
                            + " submission, whichever is earlier. Without a default project end, it ends 365 days after its submission."
                            + " Stored ends stay as they are.")
    @ApiResponse(responseCode = "204", description = "The team project has no end of its own")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The project's end is cleared and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT_WORK_END")
    @RecentSignInExempt(reason = "clears a date that only later submissions read; an admin can set it again")
    public ResponseEntity<Void> clear(WorkspaceContext workspace, @PathVariable UUID teamProjectId) {
        workEnds.clear(workspace.id(), teamProjectId);
        return ResponseEntity.noContent().build();
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
