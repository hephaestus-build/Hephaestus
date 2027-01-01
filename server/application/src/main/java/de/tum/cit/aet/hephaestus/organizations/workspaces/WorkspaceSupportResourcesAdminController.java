package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateSupportResourcesRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** A workspace admin sets the workspace's own support resources. A personal space has none to set. */
@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@RequestMapping("/support-resources")
@RequiredArgsConstructor
public class WorkspaceSupportResourcesAdminController {
    private final WorkspaceSupportResourcesService supportResources;

    @PutMapping
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_SUPPORT_RESOURCES")
    @Operation(
            operationId = "updateWorkspaceSupportResources",
            summary = "Set or clear the workspace's own support resources")
    public SupportResourcesDTO update(
            WorkspaceContext context, @Valid @RequestBody UpdateSupportResourcesRequestDTO body) {
        return supportResources.update(context.id(), body.text());
    }
}
