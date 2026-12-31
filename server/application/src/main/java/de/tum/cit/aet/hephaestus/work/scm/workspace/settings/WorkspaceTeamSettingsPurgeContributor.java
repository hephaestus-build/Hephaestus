package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WorkspaceTeamSettingsPurgeContributor implements WorkspacePurgeContributor {
    private final WorkspaceTeamSettingsRepository teams;

    @Override
    public int getOrder() {
        return -300;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        teams.deleteAllByWorkspaceId(workspaceId);
    }
}
