package de.tum.cit.aet.hephaestus.accounts.auth.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.IntegrationAppService;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.IntegrationAppService.Administration;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.AppRegistrationsDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
    @RateLimitExempt(reason = "Reads app settings without contacting a provider.")
    @Operation(operationId = "listInstanceApps", summary = "List apps registered for this instance")
    public ResponseEntity<AppRegistrationsDTO> list() {
        return ResponseEntity.ok(apps.list(Administration.INSTANCE));
    }

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Stores credentials locally without contacting a provider.")
    @Operation(operationId = "registerInstanceApp", summary = "Register an app for this instance")
    public ResponseEntity<IntegrationAppDTO> create(@Valid @RequestBody RegisterAppDTO body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(apps.create(Administration.INSTANCE, body));
    }

    @PatchMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Updates local settings without contacting a provider.")
    @Operation(
            operationId = "updateInstanceApp",
            summary = "Change credentials, disable or enable an app for this instance")
    public ResponseEntity<IntegrationAppDTO> update(@PathVariable UUID id, @Valid @RequestBody UpdateAppDTO body) {
        return ResponseEntity.ok(apps.update(Administration.INSTANCE, id, body));
    }
}
