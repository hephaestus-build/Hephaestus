package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpClientGrantErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Accounts owns the grants and does not know the purge of a workspace. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class McpClientGrantPurgeAdapter implements WorkspacePurgeContributor {
    private final McpClientGrantErasure grants;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        grants.eraseWorkspace(workspaceId);
    }
}
