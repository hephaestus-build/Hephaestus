package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Outline admin connection surface for the kind-specific credential concern: the token health probe.
 * The health snapshot ({@code GET /connections/{id}/sync}) and the manual full-reconcile trigger
 * ({@code POST /connections/{id}/sync/jobs}) live in the unified sync-observability API — see
 * {@code de.tum.cit.aet.hephaestus.work.outline.status.OutlineConnectionSyncStateProvider} and
 * {@code OutlineIntegrationSyncRunner}.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/outline")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@Tag(name = "Connections", description = "Workspace integration connection management")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class OutlineConnectionAdminController {

    private final OutlineConnectionAdminService adminService;

    public OutlineConnectionAdminController(OutlineConnectionAdminService adminService) {
        this.adminService = adminService;
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/api-key")
    @Operation(
            operationId = "getOutlineApiKeyStatus",
            summary = "Live state of the API key behind this workspace's Outline connection",
            description = "Probes Outline directly. Reports whether the key is still accepted and, when the key "
                    + "may list itself, its name, expiry and last use. Outline cannot rotate a key from a key, so an "
                    + "expiring key is renewed in Outline and re-entered here.")
    @ApiResponse(responseCode = "200", description = "API key state returned")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no ACTIVE Outline connection",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<OutlineApiKeyStatusDTO> getOutlineApiKeyStatus(WorkspaceContext workspace) {
        return ResponseEntity.ok(adminService.tokenStatus(workspace.id()));
    }

    @ExceptionHandler(DeferredUntilException.class)
    ResponseEntity<ProblemDetail> handleRateLimited(DeferredUntilException exception) {
        ProblemDetail problem = ProblemType.OUTLINE_RATE_LIMITED.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Outline is limiting requests",
                "Outline is limiting how fast Hephaestus can send requests. Try again in a moment.");
        long seconds = Duration.between(Instant.now(), exception.until()).toSeconds();
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(0, seconds) + 1))
                .body(problem);
    }

    @ExceptionHandler(OutlineApiException.class)
    ProblemDetail handleApiFailure(OutlineApiException exception) {
        return ProblemType.OUTLINE_UNREACHABLE.problem(
                HttpStatus.BAD_GATEWAY,
                "Hephaestus could not reach the Outline server",
                LoggingUtils.sanitizeForLog(exception.getMessage()));
    }
}
