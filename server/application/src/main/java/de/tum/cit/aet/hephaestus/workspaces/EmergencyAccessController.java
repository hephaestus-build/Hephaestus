package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.EmergencyAccessService.EmergencyGrantDTO;
import de.tum.cit.aet.hephaestus.workspaces.EmergencyAccessService.TargetDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin")
@Tag(name = "Organizations")
@RequiredArgsConstructor
public class EmergencyAccessController {
    private final EmergencyAccessService access;

    public record StartEmergencyAccessDTO(
            @NotBlank @Size(max = 500) String reason) {}

    @GetMapping("/organizations/{organizationId}/emergency-access")
    @RequireInstanceAdmin
    @Operation(operationId = "listEmergencyWorkspaces", summary = "List teams that can receive emergency help")
    public ResponseEntity<List<TargetDTO>> targets(@PathVariable long organizationId) {
        return ResponseEntity.ok(access.targets(organizationId));
    }

    @GetMapping("/workspaces/{workspaceId}/emergency-access")
    @RequireOrganizationAdmin
    @Operation(
            operationId = "listEmergencyAccess",
            summary = "List emergency access to a workspace in this organization")
    public ResponseEntity<List<EmergencyGrantDTO>> history(@PathVariable long workspaceId) {
        return ResponseEntity.ok(access.history(workspaceId));
    }

    @PostMapping("/organizations/{organizationId}/emergency-access/{workspaceId}")
    @RequireInstanceAdmin
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "EMERGENCY_ACCESS_CHANGED")
    @Operation(operationId = "startEmergencyAccess", summary = "Start one hour of emergency access to a team workspace")
    public ResponseEntity<EmergencyGrantDTO> start(
            @PathVariable long organizationId,
            @PathVariable long workspaceId,
            @Valid @RequestBody StartEmergencyAccessDTO body) {
        return ResponseEntity.ok(access.start(organizationId, workspaceId, body.reason()));
    }

    @DeleteMapping("/organizations/{organizationId}/emergency-access/{workspaceId}/{grantId}")
    @RequireInstanceAdmin
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "EMERGENCY_ACCESS_CHANGED")
    @Operation(operationId = "endEmergencyAccess", summary = "End your emergency access to this workspace")
    public ResponseEntity<EmergencyGrantDTO> end(
            @PathVariable long organizationId, @PathVariable long workspaceId, @PathVariable long grantId) {
        return ResponseEntity.ok(access.end(organizationId, workspaceId, grantId));
    }
}
