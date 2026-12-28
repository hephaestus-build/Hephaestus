package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/teams")
@Tag(name = "Teams", description = "Team management within workspace")
public class TeamController {

    private static final Logger log = LoggerFactory.getLogger(TeamController.class);

    private final TeamService teamService;

    public TeamController(TeamService teamService) {
        this.teamService = teamService;
    }

    @GetMapping
    @Operation(
            summary = "List teams",
            description = "Workspace admins can list all teams. The team list for members omits hidden teams and their"
                    + " subteams. Members see a secret team only when they are in it. A private group is not a secret"
                    + " team. Members see a repository and its labels when Hephaestus confirms that every current"
                    + " member can read it on the provider.")
    public ResponseEntity<List<TeamInfoDTO>> getAllTeams(WorkspaceContext workspaceContext) {
        log.debug("Listing teams: workspaceId={}", workspaceContext.id());
        return ResponseEntity.ok(teamService.getAllTeams(workspaceContext.id()));
    }

    @GetMapping("/{teamId}")
    @Operation(operationId = "getWorkspaceTeam", summary = "Read a team in the workspace")
    public TeamInfoDTO getWorkspaceTeam(WorkspaceContext context, @PathVariable Long teamId) {
        return teamService
                .teamInfo(context.id(), teamId)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This workspace has no such team."));
    }

    /** Hidden teams are excluded from workspace activity filters. */
    @PatchMapping("/{id}/visibility")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "Update team visibility", description = "Show or hide a team in workspace activity")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_VISIBILITY")
    public ResponseEntity<Void> updateTeamVisibility(
            WorkspaceContext workspaceContext, @PathVariable Long id, @Valid @RequestBody VisibilityUpdateDTO request) {
        log.info("Updating team visibility: teamId={}, workspaceId={}", id, workspaceContext.id());

        if (!teamService.updateTeamVisibility(workspaceContext.id(), id, request.hidden())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This workspace has no such team.");
        }
        return ResponseEntity.ok().build();
    }

    @PatchMapping("/{teamId}/repositories/{repositoryId}/visibility")
    @Operation(summary = "Show or hide a repository in this team's activity")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_VISIBILITY")
    public ResponseEntity<Void> updateRepositoryVisibility(
            WorkspaceContext workspaceContext,
            @PathVariable Long teamId,
            @PathVariable Long repositoryId,
            @Valid @RequestBody VisibilityUpdateDTO request) {
        log.info(
                "Updating repository visibility: repositoryId={}, teamId={}, workspaceId={}",
                repositoryId,
                teamId,
                workspaceContext.id());

        if (!teamService.updateRepositoryVisibility(workspaceContext.id(), teamId, repositoryId, request.hidden())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "This workspace has no such team, or the team has no such repository.");
        }
        return ResponseEntity.ok().build();
    }
}
