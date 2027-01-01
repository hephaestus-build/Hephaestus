package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.AppRegistrationsDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@RequestMapping("/integration-apps")
@RequireAtLeastWorkspaceAdmin
@Tag(name = "Integration apps")
@RequiredArgsConstructor
public class WorkspaceAppController {
    private final AppRegistrations apps;

    @GetMapping
    @RateLimitExempt(reason = "Reads app settings without contacting a provider.")
    @Operation(operationId = "listWorkspaceApps", summary = "List apps registered for this workspace")
    public ResponseEntity<AppRegistrationsDTO> list(WorkspaceContext workspace) {
        return ResponseEntity.ok(apps.list(workspace.id()));
    }

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Stores credentials locally without contacting a provider.")
    @Operation(operationId = "registerWorkspaceApp", summary = "Register an app for this workspace")
    public ResponseEntity<IntegrationAppDTO> create(
            WorkspaceContext workspace, @Valid @RequestBody RegisterAppDTO body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(apps.create(workspace.id(), body));
    }

    @PatchMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Updates local settings without contacting a provider.")
    @Operation(
            operationId = "updateWorkspaceApp",
            summary = "Change credentials, disable or enable an app for this workspace")
    public ResponseEntity<IntegrationAppDTO> update(
            WorkspaceContext workspace, @PathVariable UUID id, @Valid @RequestBody UpdateAppDTO body) {
        return ResponseEntity.ok(apps.update(workspace.id(), id, body));
    }
}
