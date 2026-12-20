package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.CreateTeamProjectRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinLinkDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * A workspace admin's team projects (ADR 0165). It shows each team and its members, never the team's work. Every route
 * answers 404 while team mentoring is off in the workspace.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/admin/team-projects")
@RequiredArgsConstructor
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
public class TeamProjectController {

    private static final int MAX_PAGE_SIZE = 100;

    private final TeamProjectService teamProjects;

    @GetMapping
    @Operation(operationId = "listTeamProjects", summary = "List the workspace's team projects by name")
    @ApiResponse(responseCode = "200", description = "One page of team projects")
    @ApiResponse(
            responseCode = "404",
            description = "Team mentoring is off in the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public OffsetPageDTO<TeamProjectDTO> list(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return teamProjects.list(workspace.id(), page, size);
    }

    @PostMapping
    @Operation(operationId = "createTeamProject", summary = "Create a team project")
    @ApiResponse(
            responseCode = "201",
            description = "The team project, new or created earlier with the same request key and name",
            content = @Content(schema = @Schema(implementation = TeamProjectDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Team mentoring is off in the workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The request key created a team with another name or a removed team, or another change got in"
                    + " the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public ResponseEntity<TeamProjectDTO> create(
            WorkspaceContext workspace, @Valid @RequestBody CreateTeamProjectRequestDTO request) {
        var team = teamProjects.create(workspace.id(), request.name(), request.requestKey());
        return ResponseEntity.status(HttpStatus.CREATED).body(team);
    }

    @DeleteMapping("/{teamId}")
    @Operation(
            operationId = "removeTeamProject",
            summary = "Remove a team project",
            description = "Its members lose access, and every version the team submitted is withdrawn. A removed team"
                    + " cannot be restored.")
    @ApiResponse(responseCode = "204", description = "The team project is removed, now or earlier")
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
            description = "The team is removed and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    @RecentSignInExempt(reason = "removes one of the workspace's team projects after a confirmation; grants no access")
    public ResponseEntity<Void> remove(WorkspaceContext workspace, @PathVariable UUID teamId) {
        teamProjects.remove(workspace.id(), teamId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{teamId}/members/{accountId}")
    @Operation(
            operationId = "addTeamProjectMember",
            summary = "Add a workspace member to a team project",
            description = "The membership begins now. Adding a member again changes nothing.")
    @ApiResponse(responseCode = "204", description = "The account is a member of the team project")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project or no current member with an active account for this"
                    + " id, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public ResponseEntity<Void> addMember(
            WorkspaceContext workspace, @PathVariable UUID teamId, @PathVariable long accountId) {
        teamProjects.addMember(workspace.id(), teamId, accountId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{teamId}/members/{accountId}")
    @Operation(
            operationId = "removeTeamProjectMember",
            summary = "Remove a member from a team project",
            description = "The person loses access at once. Adding them again restores nothing.")
    @ApiResponse(responseCode = "204", description = "The account is not a member of the team project")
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
            description = "The member is removed and the recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    @RecentSignInExempt(reason = "takes one member out of a team project; an admin can add the member again")
    public ResponseEntity<Void> removeMember(
            WorkspaceContext workspace, @PathVariable UUID teamId, @PathVariable long accountId) {
        teamProjects.removeMember(workspace.id(), teamId, accountId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{teamId}/join-link")
    @Operation(operationId = "getTeamProjectJoinLink", summary = "Read a team project's join link")
    @ApiResponse(
            responseCode = "200",
            description = "The team's join link",
            content = @Content(schema = @Schema(implementation = TeamProjectJoinLinkDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The team project has no working join link or does not exist, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectJoinLinkDTO joinLink(WorkspaceContext workspace, @PathVariable UUID teamId) {
        return teamProjects.joinLink(workspace.id(), teamId);
    }

    @PostMapping("/{teamId}/join-link")
    @Operation(
            operationId = "createTeamProjectJoinLink",
            summary = "Make a team project's join link",
            description = "A signed-in person who has the link can join the team, and becomes a member of the workspace"
                    + " if they are not one. Where the workspace's members come from a provider roster sync, only"
                    + " current members can join. A team has one link, which stops working 30 days after it was made."
                    + " A repeated call answers a working link unchanged and replaces an expired one. To end a link"
                    + " sooner, revoke it.")
    @ApiResponse(
            responseCode = "201",
            description = "The new join link",
            content = @Content(schema = @Schema(implementation = TeamProjectJoinLinkDTO.class)))
    @ApiResponse(
            responseCode = "200",
            description = "The team's working join link, made earlier",
            content = @Content(schema = @Schema(implementation = TeamProjectJoinLinkDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    public ResponseEntity<TeamProjectJoinLinkDTO> createJoinLink(
            WorkspaceContext workspace, @PathVariable UUID teamId) {
        var made = teamProjects.createJoinLink(workspace.id(), teamId);
        return ResponseEntity.status(made.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(made.link());
    }

    @DeleteMapping("/{teamId}/join-link")
    @Operation(
            operationId = "revokeTeamProjectJoinLink",
            summary = "Revoke a team project's join link",
            description = "The link stops working at once. People who joined through it stay members.")
    @ApiResponse(responseCode = "204", description = "The team project has no join link, now or earlier")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "TEAM_PROJECT")
    @RecentSignInExempt(reason = "ends a join link; it grants no access and staff can make a new one")
    public ResponseEntity<Void> revokeJoinLink(WorkspaceContext workspace, @PathVariable UUID teamId) {
        teamProjects.revokeJoinLink(workspace.id(), teamId);
        return ResponseEntity.noContent().build();
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
