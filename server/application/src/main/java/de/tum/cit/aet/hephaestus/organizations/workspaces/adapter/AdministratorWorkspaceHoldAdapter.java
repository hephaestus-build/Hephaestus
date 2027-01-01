package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class AdministratorWorkspaceHoldAdapter implements AdministratorWorkspaceHold {
    private final WorkspaceRepository workspaces;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdWorkspacesOf(long administratorAccountId) {
        workspaces.lockTeamWorkspacesForShareOf(administratorAccountId);
    }
}
