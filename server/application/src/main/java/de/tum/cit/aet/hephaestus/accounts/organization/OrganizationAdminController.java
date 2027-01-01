package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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

    public record CreateOrganizationRequestDTO(
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(max = 253) String host) {}

    public record OrganizationViewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long id,

            @NonNull String name,
            @NonNull String host,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean first,

            Organization.@NonNull State state) {
        static OrganizationViewDTO from(Organization row) {
            return new OrganizationViewDTO(row.getId(), row.getName(), row.getHost(), row.isFirst(), row.getState());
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

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "ORGANIZATION_CREATED")
    @Operation(operationId = "createOrganization", summary = "Create an organization on its own host")
    public ResponseEntity<OrganizationViewDTO> create(@Valid @RequestBody CreateOrganizationRequestDTO body) {
        var row = administration.create(CurrentAccount.requireId(), body.name(), body.host());
        return ResponseEntity.status(HttpStatus.CREATED).body(OrganizationViewDTO.from(row));
    }
}
