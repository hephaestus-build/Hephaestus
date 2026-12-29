package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpClientGrantErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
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
