package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceSecurityExpressions;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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

    private static final String GITLAB_LIMITS_REQUESTS = "GitLab limits requests; Retry-After says when to try again";

    private final GitLabTokenValidationService gitLabTokenValidationService;
    private final WorkspaceSecurityExpressions workspaces;

    public GitLabTokenValidationController(
            GitLabTokenValidationService gitLabTokenValidationService, WorkspaceSecurityExpressions workspaces) {
        this.gitLabTokenValidationService = gitLabTokenValidationService;
        this.workspaces = workspaces;
    }

    @RateLimited(RateLimit.GITLAB_TOKEN_VALIDATION)
    @PostMapping("/token-validation")
    @Operation(summary = "Validate a GitLab access token before workspace creation")
    @ApiResponse(
            responseCode = "200",
            description = "GitLab accepts the token",
            content = @Content(schema = @Schema(implementation = GitLabTokenValidationResponseDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The token is absent, or the server address is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "GitLab refuses the token or its scope, or this instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not answer the check",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = GITLAB_LIMITS_REQUESTS,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<GitLabTokenValidationResponseDTO> validateGitLabToken(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request) {
        workspaces.canCreate();
        return ResponseEntity.ok(
                gitLabTokenValidationService.validateToken(request.accessToken(), request.serverUrl()));
    }

    @RateLimited(RateLimit.GITLAB_TOKEN_VALIDATION)
    @PostMapping("/groups")
    @Operation(summary = "List one page of the GitLab groups that the user of an access token is a member of")
    @ApiResponse(
            responseCode = "200",
            description = "One page of groups, ordered by name; nextCursor is absent on the last page")
    @ApiResponse(
            responseCode = "400",
            description = "The token is absent, or the cursor or the server address is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "GitLab refuses the token or its scope, or this instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not return the groups",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = GITLAB_LIMITS_REQUESTS,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<CursorPageDTO<GitLabGroupDTO>> listGitLabGroups(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Size(max = 255) @Nullable String search) {
        workspaces.canCreate();
        return ResponseEntity.ok(gitLabTokenValidationService.listAccessibleGroups(
                request.accessToken(), request.serverUrl(), cursor, search));
    }

    @RateLimited(RateLimit.GITLAB_TOKEN_VALIDATION)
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
                    "GitLab refuses the token or its scope, the token cannot read the group, or this instance reads another GitLab server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not return the projects",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = GITLAB_LIMITS_REQUESTS,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<CursorPageDTO<GitLabProjectDTO>> listGitLabProjects(
            @Valid @RequestBody GitLabTokenValidationRequestDTO request,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Size(max = 255) @Nullable String search) {
        workspaces.canCreate();
        return ResponseEntity.ok(gitLabTokenValidationService.listGroupProjects(
                request.accessToken(), request.serverUrl(), request.groupFullPath(), cursor, search));
    }
}
