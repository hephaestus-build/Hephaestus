package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceAdminPasskeyPolicy implements WorkspaceAdminAssurance {
    private final WorkspaceRepository workspaces;
    private final AdminPasskeyAccess access;

    @Override
    public void require(boolean sensitive) {
        var context = WorkspaceContextHolder.getContext();
        if (context == null) {
            throw new IllegalStateException("Workspace context is required");
        }
        // The filter already verified the real account before entering the customer organization.
        if (WorkspaceElevationContext.isElevated(context.id())) return;
        var workspace = workspaces.findById(context.id()).orElseThrow();
        access.requireWorkspaceAdmin(workspace.isAdminPasskeyRequired(), SecurityUtils.isSuperAdmin(), sensitive);
    }
}
