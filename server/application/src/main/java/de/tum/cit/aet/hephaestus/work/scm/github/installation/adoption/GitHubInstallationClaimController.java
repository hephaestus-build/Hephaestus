package de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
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
    public GitHubInstallationClaimDTO claim(
            @PathVariable long installationId, @Valid @RequestBody GitHubInstallationClaimRequestDTO request) {
        long accountId = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
        return claims.claim(installationId, request.code(), accountId);
    }
}
