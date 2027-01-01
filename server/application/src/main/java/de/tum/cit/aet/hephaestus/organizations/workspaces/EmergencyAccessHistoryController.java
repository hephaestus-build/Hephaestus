package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.EmergencyAccessService.EmergencyGrantDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The organization administrator can audit grants without membership in the workspace. */
@RestController
@ConditionalOnServerRole
@RequireOrganizationAdmin
@RequestMapping("/admin/workspaces")
@Tag(name = "Organizations")
@RequiredArgsConstructor
public class EmergencyAccessHistoryController {
    private final EmergencyAccessService access;

    @GetMapping("/{workspaceId}/emergency-access")
    @Operation(
            operationId = "listEmergencyAccess",
            summary = "List emergency access to a workspace in this organization")
    public ResponseEntity<List<EmergencyGrantDTO>> history(@PathVariable long workspaceId) {
        return ResponseEntity.ok(access.history(workspaceId));
    }
}
