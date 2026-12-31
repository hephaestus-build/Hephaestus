package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabRepositorySelectionDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabStoppedProjectDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserTeamsDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.util.UriComponentsBuilder;

@WorkspaceScopedController
@TeamOnly
@Tag(name = "workspace")
@RequiredArgsConstructor
@Validated
public class ScmWorkspaceController {
    private final WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;
    private final PublicApiUrls publicApiUrls;
    private final UsersWithTeamsService usersWithTeams;
    private final GitLabRepositorySelectionService gitLabRepositorySelectionService;
    private final GitLabStoppedProjectService gitLabStoppedProjectService;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/repositories")
    @Operation(summary = "Add a repository to a workspace monitor list")
    @ApiResponse(responseCode = "201", description = "Repository added to the monitor list")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(
            reason = "which repositories are synced is ingestion scope, not a control that gates"
                    + " delivery; not recorded")
    public ResponseEntity<Void> addRepositoryToMonitor(
            WorkspaceContext workspaceContext, @RequestParam long connectionId, @RequestParam String nameWithOwner) {
        workspaceRepositoryMonitorService.addRepositoryToMonitor(workspaceContext, connectionId, nameWithOwner);
        URI location = UriComponentsBuilder.fromUri(
                        publicApiUrls.uri("/workspaces/{workspaceSlug}/repositories", workspaceContext.slug()))
                .queryParam("connectionId", connectionId)
                .build()
                .toUri();
        return ResponseEntity.created(location).build();
    }

    @RecentSignInExempt(reason = "a workspace admin can monitor the repository again, and the next sync restores it")
    @DeleteMapping("/repositories")
    @Operation(summary = "Remove a repository from a workspace monitor list")
    @ApiResponse(responseCode = "204", description = "Repository removed from the monitor list")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(
            reason = "which repositories are synced is ingestion scope, not a control that gates"
                    + " delivery; not recorded")
    public ResponseEntity<Void> removeRepositoryToMonitor(
            WorkspaceContext workspaceContext, @RequestParam long connectionId, @RequestParam String nameWithOwner) {
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(workspaceContext, connectionId, nameWithOwner);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/repositories/stopped")
    @Operation(summary = "List stopped GitLab projects whose synced work the workspace still keeps")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<List<GitLabStoppedProjectDTO>> getStoppedGitLabProjects(
            WorkspaceContext workspaceContext, @RequestParam long connectionId) {
        return ResponseEntity.ok(
                gitLabStoppedProjectService.getStoppedProjects(workspaceContext.id(), connectionId).stream()
                        .map(kept ->
                                new GitLabStoppedProjectDTO(String.valueOf(kept.itemId()), kept.path(), kept.receipt()))
                        .toList());
    }

    @RecentSignInExempt(reason = "a workspace admin can add the project again, and the next sync restores its work")
    @DeleteMapping("/repositories/stopped/{repositoryItemId}")
    @Operation(summary = "Remove the synced work a workspace keeps from a stopped GitLab project")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "STOPPED_PROJECT_WORK")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeStoppedGitLabProject(
            WorkspaceContext workspaceContext,
            @RequestParam long connectionId,
            @PathVariable long repositoryItemId,
            @RequestParam UUID stopReceipt) {
        gitLabStoppedProjectService.removeStoppedProjectOfItem(
                workspaceContext.id(), connectionId, repositoryItemId, stopReceipt);
    }

    @GetMapping("/repositories/selection")
    @Operation(summary = "Read whether a GitLab workspace follows every project of its group or only selected ones")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<GitLabRepositorySelectionDTO> getGitLabRepositorySelection(
            WorkspaceContext workspaceContext, @RequestParam long connectionId) {
        return ResponseEntity.ok(new GitLabRepositorySelectionDTO(
                gitLabRepositorySelectionService.getGitLabRepositorySelection(workspaceContext, connectionId)));
    }

    @PatchMapping("/repositories/selection")
    @Operation(
            summary = "Choose whether a GitLab workspace follows every project of its group or only the projects"
                    + " it monitors")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROJECT_SELECTION")
    public ResponseEntity<GitLabRepositorySelectionDTO> updateGitLabRepositorySelection(
            WorkspaceContext workspaceContext,
            @RequestParam long connectionId,
            @Valid @RequestBody GitLabRepositorySelectionDTO request) {
        return ResponseEntity.ok(
                new GitLabRepositorySelectionDTO(gitLabRepositorySelectionService.updateGitLabRepositorySelection(
                        workspaceContext, connectionId, request.repositorySelection())));
    }

    @GetMapping("/users")
    @RequireAtLeastWorkspaceAdmin
    @Operation(summary = "List workspace users and the teams they belong to")
    public ResponseEntity<List<UserTeamsDTO>> getUsersWithTeams(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(usersWithTeams.getUsersWithTeams(workspaceContext));
    }
}
