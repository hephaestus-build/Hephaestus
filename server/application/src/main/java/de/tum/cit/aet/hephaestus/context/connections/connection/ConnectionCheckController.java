package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** Whether the access of one connection still works, in each tool. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/check")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections")
public class ConnectionCheckController {
    private final ConnectionChecks checks;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping
    @Operation(
            operationId = "checkConnection",
            summary = "Ask the provider whether a connection still works",
            description =
                    "Hephaestus asks the provider now. It only reads, and it sends no message. The answer says whether the "
                            + "provider still accepts the stored access, which needed permissions are missing and whether "
                            + "the connection can write, as far as the provider says so.")
    @ApiResponse(responseCode = "200", description = "What the provider says about the connection")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no active connection with this ID, or the connection has no credential",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The integration is off on this server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer about the connection",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider limits requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ConnectionCheckDTO checkConnection(WorkspaceContext workspace, @PathVariable long connectionId) {
        return checks.check(workspace.id(), connectionId);
    }
}
