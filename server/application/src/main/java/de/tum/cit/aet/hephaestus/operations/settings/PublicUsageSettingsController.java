package de.tum.cit.aet.hephaestus.operations.settings;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicyDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The instance admin's switch of the public usage page (ADR 0153 decision 16). Withdrawals live with the releases. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/public-usage")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class PublicUsageSettingsController {
    private final PublicUsagePolicyService policy;

    /** The key is required, also as null: a body that leaves it out is refused, and never removes a saved choice. */
    public record UpdatePublicUsagePolicyDTO(
            @JsonProperty(required = true)
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    nullable = true,
                    description = "The choice to save. Null removes the saved choice, and the default applies.")
            @Nullable
            Boolean allowed) {}

    @GetMapping
    @Operation(operationId = "getPublicUsagePolicy", summary = "Get the instance public usage policy")
    public PublicUsagePolicyDTO get() {
        return PublicUsagePolicyDTO.of(policy.state());
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_USAGE_CHANGED")
    @Operation(operationId = "updatePublicUsagePolicy", summary = "Turn the public usage page on or off")
    public PublicUsagePolicyDTO update(@Valid @RequestBody UpdatePublicUsagePolicyDTO body) {
        return PublicUsagePolicyDTO.of(policy.update(body.allowed()));
    }
}
