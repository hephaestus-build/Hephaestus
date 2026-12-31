package de.tum.cit.aet.hephaestus.actions.adapter;

import de.tum.cit.aet.hephaestus.actions.declared.ActionSettings;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes the proposed actions and the action settings of a purged workspace. A personal space has no settings. */
@Component
@RequiredArgsConstructor
public class DeclaredActionPurge implements WorkspacePurgeContributor, WorkspaceBoundPurge {
    private final DeclaredActions actions;
    private final ActionSettings settings;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        actions.eraseWorkspace(workspaceId);
    }

    @Override
    public void deleteBoundRows(long workspaceId) {
        settings.eraseWorkspace(workspaceId);
    }

    /** Before the outbox rows: an attempt asks for the row of its action, and withdraws when it is gone. */
    @Override
    public int getOrder() {
        return 900;
    }
}
