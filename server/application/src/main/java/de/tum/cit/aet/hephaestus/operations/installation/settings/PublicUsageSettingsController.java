package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The instance admin's switch of the Statistics page. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/public-usage")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class PublicUsageSettingsController {
    private final PublicUsagePolicyService policy;

    public record UpdatePublicUsagePolicyDTO(
            @NonNull @NotNull Boolean allowed) {}

    @GetMapping
    @Operation(operationId = "getPublicUsagePolicy", summary = "Get whether this installation publishes its statistics")
    public PublicUsagePolicyDTO get() {
        return policy.policy();
    }

    @PutMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_USAGE_CHANGED")
    @Operation(operationId = "updatePublicUsagePolicy", summary = "Turn the public usage page on or off")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = PublicUsagePolicyDTO.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and nothing changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PublicUsagePolicyDTO update(@Valid @RequestBody UpdatePublicUsagePolicyDTO body) {
        return policy.update(body.allowed());
    }

    @DeleteMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PUBLIC_USAGE_CHANGED")
    @Operation(
            operationId = "resetPublicUsagePolicy",
            summary = "Let the configuration of the server decide about the public usage page")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = PublicUsagePolicyDTO.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The audit trail is unavailable, and nothing changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public PublicUsagePolicyDTO reset() {
        return policy.update(null);
    }
}
