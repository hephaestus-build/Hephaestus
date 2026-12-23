package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabGroupDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.GitLabTokenValidationResponseDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** GitLab-specific REST endpoints used during the workspace creation wizard. */
@RestController
@RequestMapping("/workspaces/gitlab")
@Validated
@PreAuthorize("isAuthenticated()")
@ApiResponse(
        responseCode = "403",
        description = "Only an instance admin may create a workspace here, or GitLab is not enabled",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class GitLabTokenValidationController {

    private final GitLabTokenValidationService gitLabTokenValidationService;
    private final WorkspaceProperties workspaceProperties;

    public GitLabTokenValidationController(
            GitLabTokenValidationService gitLabTokenValidationService, WorkspaceProperties workspaceProperties) {
        this.gitLabTokenValidationService = gitLabTokenValidationService;
        this.workspaceProperties = workspaceProperties;
    }

    /** The wizard's provider checks follow the same actor gate as workspace creation. */
    private void requireWorkspaceCreator() {
        if (workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY
                && !SecurityUtils.isSuperAdmin()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "An instance admin must create workspaces on this deployment.");
        }
    }

    @PostMapping("/token-validation")
    @Operation(summary = "Validate a GitLab access token before workspace creation")
    @ApiResponse(
            responseCode = "200",
            description = "Validation result",
            content = @Content(schema = @Schema(implementation = GitLabTokenValidationResponseDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The token is absent, or the server address is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "This instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<GitLabTokenValidationResponseDTO> validateGitLabToken(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request) {
        requireWorkspaceCreator();
        GitLabTokenValidationResponseDTO result = gitLabTokenValidationService.validateToken(
                request.accessToken(), request.serverUrl(), request.groupFullPath());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/groups")
    @Operation(summary = "List GitLab groups accessible to an access token")
    @ApiResponse(
            responseCode = "200",
            description = "Accessible groups",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = GitLabGroupDTO.class))))
    @ApiResponse(
            responseCode = "400",
            description = "The token is absent, or the server address is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "GitLab refused the token, or this instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not return the groups",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<GitLabGroupDTO>> listGitLabGroups(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request) {
        requireWorkspaceCreator();
        List<GitLabGroupDTO> groups =
                gitLabTokenValidationService.listAccessibleGroups(request.accessToken(), request.serverUrl());
        return ResponseEntity.ok(groups);
    }

    @PostMapping("/projects")
    @Operation(
            summary = "List one page of the projects in a GitLab group and its subgroups that an access token can read")
    @ApiResponse(
            responseCode = "200",
            description = "One page of projects, ordered by path; nextCursor is absent on the last page")
    @ApiResponse(
            responseCode = "400",
            description = "The token or the group is absent, or the cursor or the server address is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description =
                    "GitLab refused the token, the token cannot read the group, or this instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not return the projects",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<CursorPageDTO<GitLabProjectDTO>> listGitLabProjects(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Size(max = 255) @Nullable String search) {
        requireWorkspaceCreator();
        return ResponseEntity.ok(gitLabTokenValidationService.listGroupProjects(
                request.accessToken(), request.serverUrl(), request.groupFullPath(), cursor, search));
    }
}
