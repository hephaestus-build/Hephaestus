package de.tum.cit.aet.hephaestus.accounts.clients.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.AppRegistrationsDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.IntegrationAppService;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.IntegrationAppService.Administration;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/instance/integration-apps")
@RequireInstanceAdmin
@Tag(name = "Integration apps")
@RequiredArgsConstructor
public class InstanceAppController {
    private final IntegrationAppService apps;

    @GetMapping
    @Operation(operationId = "listInstanceApps", summary = "List apps registered for this instance")
    public ResponseEntity<AppRegistrationsDTO> list() {
        return ResponseEntity.ok(apps.list(Administration.INSTANCE));
    }

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(operationId = "registerInstanceApp", summary = "Register an app for this instance")
    public ResponseEntity<IntegrationAppDTO> create(@Valid @RequestBody RegisterAppDTO body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(apps.create(Administration.INSTANCE, body));
    }

    @PatchMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "updateInstanceApp",
            summary = "Change credentials, disable or enable an app for this instance")
    public ResponseEntity<IntegrationAppDTO> update(@PathVariable UUID id, @Valid @RequestBody UpdateAppDTO body) {
        return ResponseEntity.ok(apps.update(Administration.INSTANCE, id, body));
    }

    @DeleteMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "removeInstanceApp",
            summary = "Remove an app from this instance",
            description = "Refused while a connection or a sign-in method uses the app.")
    public ResponseEntity<Void> remove(@PathVariable UUID id) {
        apps.remove(Administration.INSTANCE, id);
        return ResponseEntity.noContent().build();
    }
}
