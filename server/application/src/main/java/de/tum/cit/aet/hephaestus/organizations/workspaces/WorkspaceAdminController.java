package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.AdminWorkspaceViewDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Workspace overview for organization administrators. Returns
 * metadata only (no tenant content), and no staff route reaches a person's private content (ADR 0164).
 * Thin adapter over {@link WorkspaceAdminService}.
 */
@RestController
@RequestMapping("/admin/workspaces")
@Tag(name = "Admin")
@RequireOrganizationAdmin
public class WorkspaceAdminController {

    private final WorkspaceAdminService workspaceAdminService;

    public WorkspaceAdminController(WorkspaceAdminService workspaceAdminService) {
        this.workspaceAdminService = workspaceAdminService;
    }

    @GetMapping
    @Operation(summary = "List all workspaces (metadata only)", operationId = "adminListWorkspaces")
    public ResponseEntity<List<AdminWorkspaceViewDTO>> list() {
        return ResponseEntity.ok(workspaceAdminService.listAll());
    }
}
