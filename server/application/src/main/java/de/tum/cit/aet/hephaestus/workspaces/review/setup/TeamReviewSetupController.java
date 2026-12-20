package de.tum.cit.aet.hephaestus.workspaces.review.setup;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A workspace admin offers a team project the practices that review its work (ADR 0165). Every route answers 404 while
 * team mentoring is off in the workspace, as the other team project routes do.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/team-projects/{teamId}/review-setup")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
public class TeamReviewSetupController {

    private final TeamReviewSetupService teamSetups;

    @PostMapping
    @Operation(
            operationId = "offerTeamReviewSetup",
            summary = "Offer a team project a set of practices as its review setup",
            description = "Offer a set of practices that review the same kind of team work. Each new offer replaces the"
                    + " team's last setup. A review that already started keeps its setup.")
    @ApiResponse(
            responseCode = "201",
            description = "The setup, new or offered earlier with the same request key, team and set of practices",
            content = @Content(schema = @Schema(implementation = TeamReviewSetupDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "Choose 1 to 20 distinct positive practice IDs and supply a request key",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description =
                    "The workspace has no such team project or no such practice in use, or team mentoring is" + " off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The request key offered another setup or one that has changed since, or another change got"
                    + " in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The practices do not all review the same kind of team work",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public ResponseEntity<TeamReviewSetupDTO> offer(
            WorkspaceContext workspace,
            @PathVariable UUID teamId,
            @Valid @RequestBody OfferTeamReviewSetupRequestDTO request) {
        var setup = teamSetups.offer(workspace.id(), teamId, request.practiceIds(), request.requestKey());
        return ResponseEntity.status(HttpStatus.CREATED).body(setup);
    }

    @DeleteMapping
    @Operation(
            operationId = "withdrawTeamReviewSetup",
            summary = "Withdraw a team project's review setup",
            description = "The team has no setup until the next offer. A review that already started keeps its setup.")
    @ApiResponse(responseCode = "204", description = "The team project has no review setup")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    @RecentSignInExempt(reason = "ends what a team project is offered for review; an admin can offer it again")
    public ResponseEntity<Void> withdraw(WorkspaceContext workspace, @PathVariable UUID teamId) {
        teamSetups.withdraw(workspace.id(), teamId);
        return ResponseEntity.noContent().build();
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
