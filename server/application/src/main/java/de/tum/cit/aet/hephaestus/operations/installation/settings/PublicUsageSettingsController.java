package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The organization admin's switch of the public usage page. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/public-usage")
@RequireOrganizationAdmin
@RequiredArgsConstructor
public class PublicUsageSettingsController {
    private final PublicUsagePolicyService policy;

    public record UpdatePublicUsagePolicyDTO(
            @NonNull @NotNull Boolean allowed) {}

    @GetMapping
    @Operation(operationId = "getPublicUsagePolicy", summary = "Get the public usage policy of this organization")
    public PublicUsagePolicyDTO get() {
        return policy.policy();
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_USAGE_CHANGED")
    @Operation(operationId = "updatePublicUsagePolicy", summary = "Turn the public usage page on or off")
    public PublicUsagePolicyDTO update(@Valid @RequestBody UpdatePublicUsagePolicyDTO body) {
        return policy.update(body.allowed());
    }

    @DeleteMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_USAGE_CHANGED")
    @Operation(
            operationId = "resetPublicUsagePolicy",
            summary = "Return the public usage page to the setting of the installation")
    public PublicUsagePolicyDTO reset() {
        return policy.update(null);
    }
}
