package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.AppRegistrationsDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/integration-apps")
@RequireAtLeastWorkspaceAdmin
@Tag(name = "Integration apps")
@ApiResponse(
        responseCode = "403",
        description = "The account cannot manage apps in this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace or app is unavailable to this account",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@RequiredArgsConstructor
public class WorkspaceAppController {
    private final AppRegistrations apps;

    @GetMapping
    @ApiResponse(responseCode = "200", description = "The workspace apps", useReturnTypeSchema = true)
    @Operation(operationId = "listWorkspaceApps", summary = "List apps registered for this workspace")
    public ResponseEntity<AppRegistrationsDTO> list(WorkspaceContext workspace) {
        return ResponseEntity.ok(apps.list(workspace.id()));
    }

    @PostMapping
    @ApiResponse(responseCode = "201", description = "The registered app", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = "The app settings are invalid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The app changed or another app is active on this server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The server could not record the app change",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(operationId = "registerWorkspaceApp", summary = "Register an app for this workspace")
    public ResponseEntity<IntegrationAppDTO> create(
            WorkspaceContext workspace, @Valid @RequestBody RegisterAppDTO body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(apps.create(workspace.id(), body));
    }

    @PatchMapping("/{id}")
    @ApiResponse(responseCode = "200", description = "The updated app", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = "The app settings are invalid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The app changed or another app is active on this server",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The server could not record the app change",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "updateWorkspaceApp",
            summary = "Change credentials, disable or enable an app for this workspace")
    public ResponseEntity<IntegrationAppDTO> update(
            WorkspaceContext workspace, @PathVariable UUID id, @Valid @RequestBody UpdateAppDTO body) {
        return ResponseEntity.ok(apps.update(workspace.id(), id, body));
    }

    @DeleteMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "removeWorkspaceApp",
            summary = "Remove an app from this workspace",
            description = "Refused while a connection or a sign-in method uses the app.")
    public ResponseEntity<Void> remove(WorkspaceContext workspace, @PathVariable UUID id) {
        apps.remove(workspace.id(), id);
        return ResponseEntity.noContent().build();
    }
}
