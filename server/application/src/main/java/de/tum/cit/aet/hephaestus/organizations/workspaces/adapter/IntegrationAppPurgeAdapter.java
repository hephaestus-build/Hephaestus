package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Accounts owns the apps and does not know the purge of a workspace. It runs after the connections ended, because their
 * removals at a provider can need the app.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class IntegrationAppPurgeAdapter implements WorkspacePurgeContributor {
    private final AppRegistrations apps;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        apps.eraseWorkspace(workspaceId);
    }
}
