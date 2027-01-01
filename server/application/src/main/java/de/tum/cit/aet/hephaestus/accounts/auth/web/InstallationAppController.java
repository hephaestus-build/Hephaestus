package de.tum.cit.aet.hephaestus.accounts.auth.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.InstallationAppService;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.InstallationApps.InstallationAppDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/installation-apps")
@RequireOrganizationAdmin
@Tag(name = "Integration apps")
@RequiredArgsConstructor
public class InstallationAppController {
    private final InstallationAppService apps;

    @GetMapping
    @RateLimitExempt(reason = "Reads local app settings.")
    @Operation(operationId = "listInstallationApps", summary = "List installation apps for this organization")
    public ResponseEntity<List<InstallationAppDTO>> list() {
        return ResponseEntity.ok(apps.list());
    }

    @PutMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Records the organization's choice without contacting the provider.")
    @Operation(operationId = "allowInstallationApp", summary = "Allow this organization to use an installation app")
    public ResponseEntity<Void> allow(@PathVariable UUID id) {
        apps.choose(id, true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @RateLimitExempt(reason = "Withdraws the organization's choice without contacting the provider.")
    @Operation(
            operationId = "withdrawInstallationApp",
            summary = "Stop this organization from using an installation app")
    public ResponseEntity<Void> withdraw(@PathVariable UUID id) {
        apps.choose(id, false);
        return ResponseEntity.noContent().build();
    }
}
