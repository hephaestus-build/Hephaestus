package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PublicProfileLookup;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.FirstAdministratorClaims.PendingFirstAdminDTO;
import de.tum.cit.aet.hephaestus.accounts.signin.web.LoginProviderAdminController.CreateLoginProviderRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequireInstanceAdmin
@RequestMapping("/admin/organizations")
@Tag(name = "Organizations")
@RequiredArgsConstructor
public class OrganizationAdminController {
    private final OrganizationAdministration administration;
    private final PublicProfileLookup lookup;

    public record FirstAdminCandidateDTO(
            @NonNull String subject,
            @NonNull String username,
            @Nullable String name,
            @Nullable String avatarUrl) {}

    @GetMapping("/first-admin/lookup")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "lookupFirstAdmin",
            summary = "Check a username on the organization's GitHub or GitLab server")
    public ResponseEntity<FirstAdminCandidateDTO> lookupFirstAdmin(
            @RequestParam ProviderType type,
            @RequestParam @NotBlank @Size(max = 512) String baseUrl,
            @RequestParam @NotBlank @Size(max = 255) String username) {
        var profile = lookup.lookup(IdentityProviderType.valueOf(type.name()), baseUrl, username);
        return ResponseEntity.ok(
                new FirstAdminCandidateDTO(profile.subject(), profile.username(), profile.name(), profile.avatarUrl()));
    }

    @GetMapping("/{id}/first-admin")
    @Operation(operationId = "pendingFirstAdmin", summary = "Get the sign-in server for a pending first administrator")
    public ResponseEntity<PendingFirstAdminDTO> pendingFirstAdmin(@PathVariable long id) {
        return ResponseEntity.of(administration.pending(id));
    }

    public record CreateOrganizationRequestDTO(
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(max = 253) String host,
            @NotNull @Valid CreateLoginProviderRequestDTO signIn,
            @NotBlank @Size(max = 255) String firstAdminSubject) {}

    public record FirstAdminRequestDTO(
            @NotBlank @Size(max = 255) String subject) {}

    public record OrganizationViewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @NonNull String name,
            @NonNull String host,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean first,

            Organization.@NonNull State state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long version,

            @Nullable Instant eraseAfter) {
        static OrganizationViewDTO from(Organization row) {
            return new OrganizationViewDTO(
                    row.getId(),
                    row.getName(),
                    row.getHost(),
                    row.isFirst(),
                    row.getState(),
                    row.getVersion(),
                    row.getEraseAfter());
        }
    }

    @GetMapping
    @Operation(operationId = "listOrganizations", summary = "List the organizations on this instance")
    public ResponseEntity<OffsetPageDTO<OrganizationViewDTO>> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok(
                OffsetPageDTO.from(administration.list(page, size).map(OrganizationViewDTO::from)));
    }

    public enum OrganizationAction {
        RENAME,
        CHANGE_HOST,
        SUSPEND,
        RESUME,
        REQUEST_ERASURE,
        CANCEL_ERASURE
    }

    public record ChangeOrganizationRequestDTO(
            @NotNull @Min(0) Long version,
            @NotNull OrganizationAction action,
            @Nullable @Size(max = 255) String name,

            @Schema(
                    description =
                            "The new address. Everyone signs in again there, and the passkeys of the old address are removed.")
            @Nullable
            @Size(max = 253)
            String host) {}

    @PutMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "ORGANIZATION_CHANGED")
    @Operation(
            operationId = "changeOrganization",
            summary = "Rename, move, suspend, resume or schedule the erasure of an organization")
    @ApiResponse(responseCode = "200", description = "Changed", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "409",
            description =
                    "The organization changed since it was read, or its state does not allow the change. Nothing is stored")
    public ResponseEntity<OrganizationViewDTO> change(
            @PathVariable long id, @Valid @RequestBody ChangeOrganizationRequestDTO body) {
        return ResponseEntity.ok(OrganizationViewDTO.from(administration.change(CurrentAccount.requireId(), id, body)));
    }

    @PutMapping("/{id}/first-admin")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "FIRST_ADMIN_ASSIGNED")
    @Operation(operationId = "assignFirstAdmin", summary = "Change the first administrator before they sign in")
    public ResponseEntity<Void> assignFirstAdmin(@PathVariable long id, @Valid @RequestBody FirstAdminRequestDTO body) {
        administration.assign(CurrentAccount.requireId(), id, body.subject());
        return ResponseEntity.noContent().build();
    }

    @PostMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "ORGANIZATION_CREATED")
    @Operation(operationId = "createOrganization", summary = "Create an organization on its own host")
    public ResponseEntity<OrganizationViewDTO> create(@Valid @RequestBody CreateOrganizationRequestDTO body) {
        var row = administration.create(
                CurrentAccount.requireId(),
                body.name(),
                body.host(),
                body.signIn().draft(),
                body.firstAdminSubject());
        return ResponseEntity.status(HttpStatus.CREATED).body(OrganizationViewDTO.from(row));
    }
}
