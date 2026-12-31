package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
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
    @ApiResponse(responseCode = "200", description = "What happens with the installation now")
    @ApiResponse(
            responseCode = "400",
            description = "The code from GitHub is absent or not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "GitHub does not confirm that this person can access the installation, or for a named workspace that they own its account, or the caller is not an admin of that workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The installation cannot become a workspace, or another workspace than the named one has it. The answer says why.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The GitHub App is not set up here, or GitHub did not answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public GitHubInstallationClaimDTO claim(
            @PathVariable long installationId, @Valid @RequestBody GitHubInstallationClaimRequestDTO request) {
        long accountId = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
        return claims.claim(installationId, request.code(), request.workspaceSlug(), accountId);
    }
}
