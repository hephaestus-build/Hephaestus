package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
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
    private final SyncedWorkspaces workspaces;

    public TeamController(TeamService teamService, SyncedWorkspaces workspaces) {
        this.teamService = teamService;
        this.workspaces = workspaces;
    }

    private SyncedWorkspace requireTeamWorkspace(WorkspaceContext context) {
        return workspaces
                .findTeam(context.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", context.id()));
    }

    @GetMapping
    @Operation(summary = "List teams", description = "Returns all teams in the workspace organization")
    public ResponseEntity<List<TeamInfoDTO>> getAllTeams(WorkspaceContext workspaceContext) {
        log.debug("Listing teams: workspaceId={}", workspaceContext.id());
        var workspace = requireTeamWorkspace(workspaceContext);
        List<TeamInfoDTO> teams = teamService.getAllTeams(workspace);
        return ResponseEntity.ok(teams);
    }

    /** Hidden teams are excluded from workspace activity filters. */
    @PatchMapping("/{id}/visibility")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "Update team visibility", description = "Show or hide a team in workspace activity")
    @AuditExempt(reason = "team visibility is a reporting view; teams are SCM-synced, not configured" + " here")
    public ResponseEntity<Void> updateTeamVisibility(
            WorkspaceContext workspaceContext, @PathVariable Long id, @Valid @RequestBody VisibilityUpdateDTO request) {
        log.info("Updating team visibility: teamId={}, workspaceId={}", id, workspaceContext.id());
        var workspace = requireTeamWorkspace(workspaceContext);

        if (!teamService.updateTeamVisibility(workspace.id(), id, request.hidden())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This workspace has no such team.");
        }
        return ResponseEntity.ok().build();
    }

    @PatchMapping("/{teamId}/repositories/{repositoryId}/visibility")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "repository visibility is a reporting view; grants no access")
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
        var workspace = requireTeamWorkspace(workspaceContext);

        if (!teamService.updateRepositoryVisibility(workspace.id(), teamId, repositoryId, request.hidden())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "This workspace has no such team, or the team has no such repository.");
        }
        return ResponseEntity.ok().build();
    }
}
