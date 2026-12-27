package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.submission.dto.SetTeamWorkRetentionRequestDTO;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkRetentionDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A workspace admin's default project end, which ends the time the workspace's project teams' submitted work is kept
 * (ADR 0165, policy P4). Every route answers 404 while team mentoring is off in the workspace.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/team-work/retention")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
public class TeamWorkRetentionController {

    private final TeamWorkRetentionService retention;

    @GetMapping
    @Operation(operationId = "getTeamWorkRetention", summary = "Read how long team work is kept")
    @ApiResponse(responseCode = "200", description = "The default project end and when the team work it covers ends")
    @ApiResponse(
            responseCode = "404",
            description = "Team mentoring is off in the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamWorkRetentionDTO get(WorkspaceContext workspace) {
        return retention.read(workspace.id());
    }

    @PutMapping
    @Operation(
            operationId = "setTeamWorkRetention",
            summary = "Set the default project end",
            description = "Each submitted version ends at the start of the day after the default project end plus the"
                    + " keep period, or 365 days after its submission if that is earlier. A stored end only moves"
                    + " earlier: a later default project end applies to later submissions only.")
    @ApiResponse(
            responseCode = "200",
            description = "The default project end is set",
            content = @Content(schema = @Schema(implementation = TeamWorkRetentionDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Team mentoring is off in the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The change would end submitted work earlier than planned, and confirm is absent or differs"
                    + " from the current values, which the answer carries (problem type retention-shortens), or another"
                    + " change got in the way (concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The default project end is set and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_WORK_RETENTION")
    public TeamWorkRetentionDTO set(
            WorkspaceContext workspace, @Valid @RequestBody SetTeamWorkRetentionRequestDTO request) {
        return retention.set(workspace.id(), request.defaultProjectEndsOn(), request.confirm());
    }

    @DeleteMapping
    @Operation(
            operationId = "clearTeamWorkRetention",
            summary = "Clear the default project end",
            description = "Later submissions end 365 days after they are submitted. Stored ends stay as they are.")
    @ApiResponse(responseCode = "204", description = "The workspace has no default project end")
    @ApiResponse(
            responseCode = "404",
            description = "Team mentoring is off in the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The default project end is cleared and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_WORK_RETENTION")
    @RecentSignInExempt(reason = "clears a date that only later submissions read; an admin can set it again")
    public ResponseEntity<Void> clear(WorkspaceContext workspace) {
        retention.clear(workspace.id());
        return ResponseEntity.noContent().build();
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
