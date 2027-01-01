package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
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
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** What the admin pages read about the connections of a workspace. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections", description = "Workspace integration connection management")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionCatalogController {

    private final ConnectionCatalog catalog;

    @RateLimitExempt(reason = "asks no provider, and reads only whether this instance has the settings of one")
    @GetMapping
    @ApiResponse(
            responseCode = "200",
            description = "Each connection of the workspace, with its state, progress and problem")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<ConnectionDetailDTO>> listConnections(WorkspaceContext workspace) {
        return ResponseEntity.ok(catalog.listForWorkspace(workspace.id()));
    }

    @RateLimitExempt(reason = "asks no provider, and reads only whether this instance has the settings of one")
    @GetMapping("/catalog")
    @Operation(summary = "Every integration kind this workspace could connect, joined against existing connections")
    @ApiResponse(responseCode = "200", description = "Each integration, with the connection that the workspace has")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<List<IntegrationCatalogEntryDTO>> getIntegrationCatalog(WorkspaceContext workspace) {
        return ResponseEntity.ok(catalog.catalog(workspace.id()));
    }

    @RateLimitExempt(reason = "asks no provider, and reads only whether this instance has the settings of one")
    @GetMapping("/{id}")
    @ApiResponse(responseCode = "200", description = "The connection")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ConnectionDetailDTO> read(WorkspaceContext workspace, @PathVariable Long id) {
        return ResponseEntity.ok(catalog.read(workspace.id(), id));
    }
}
