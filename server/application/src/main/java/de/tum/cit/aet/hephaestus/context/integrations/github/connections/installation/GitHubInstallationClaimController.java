package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The setup page that GitHub returns a person to after they install the app. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/github-installations")
public class GitHubInstallationClaimController {
    private final GitHubInstallationClaimService claims;

    public GitHubInstallationClaimController(GitHubInstallationClaimService claims) {
        this.claims = claims;
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/{installationId}/claim")
    @PreAuthorize("isAuthenticated()")
    @Operation(
            operationId = "claimGitHubInstallation",
            summary = "Confirm the installation that the signed-in person set up on GitHub")
    @ApiResponse(responseCode = "200", description = "The workspace that now uses this installation")
    @ApiResponse(
            responseCode = "400",
            description = "The code from GitHub or the workspace name is missing or invalid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The caller must administer the workspace and own the GitHub account that installed the app."
                    + " With the problem type installation-workspace-refused, the code is still unused and the caller"
                    + " can name another workspace. After any other refusal by this check, the caller starts again on"
                    + " GitHub",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The installation or the workspace changed. Try again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The GitHub App is not set up here, or GitHub did not answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public GitHubInstallationClaimDTO claim(
            @PathVariable @Positive long installationId,
            @Valid @RequestBody GitHubInstallationClaimRequestDTO request) {
        long accountId = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
        return claims.claim(installationId, request.code(), request.workspaceSlug(), accountId);
    }
}
