package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequireInstanceAdmin
@RequestMapping("/admin/github-installations")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an instance admin, or must sign in again",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class GitHubInstallationAdminController {
    private final GitHubInstallationAdoptionService adoptions;

    public GitHubInstallationAdminController(GitHubInstallationAdoptionService adoptions) {
        this.adoptions = adoptions;
    }

    @GetMapping
    @Operation(operationId = "listGitHubInstallations", summary = "List GitHub App installations and their decisions")
    @ApiResponse(responseCode = "200", description = "Each installation, with its decision")
    public List<GitHubInstallationDTO> list() {
        return adoptions.list();
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/{installationId}/adopt")
    @Operation(
            operationId = "adoptGitHubInstallation",
            summary =
                    "Give the installation its workspace: the one its GitHub account already has, or a new one that the signed-in admin owns")
    @ApiResponse(responseCode = "200", description = "The installation and its workspace")
    @ApiResponse(
            responseCode = "404",
            description = "No GitHub App installation has this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The installation cannot become a workspace. The answer says why.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "GitHub did not answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "GITHUB_INSTALLATION_ADOPTED")
    @RequiresRecentSignIn
    public GitHubInstallationDTO adopt(@PathVariable long installationId) {
        return adoptions.adopt(installationId, actorId());
    }

    @PostMapping("/{installationId}/decline")
    @Operation(operationId = "declineGitHubInstallation", summary = "Decline a GitHub App installation")
    @ApiResponse(responseCode = "200", description = "The declined installation")
    @ApiResponse(
            responseCode = "404",
            description = "No GitHub App installation has this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The installation does not wait for a decision",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "GITHUB_INSTALLATION_DECLINED")
    @RequiresRecentSignIn
    public GitHubInstallationDTO decline(@PathVariable long installationId) {
        return adoptions.decline(installationId, actorId());
    }

    private static long actorId() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
    }
}
