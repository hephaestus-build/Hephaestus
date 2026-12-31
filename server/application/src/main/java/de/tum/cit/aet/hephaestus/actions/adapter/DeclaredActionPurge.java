package de.tum.cit.aet.hephaestus.actions.adapter;

import de.tum.cit.aet.hephaestus.actions.declared.ActionSettings;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes the proposed actions and the action settings of a purged workspace. A personal space has no settings. An
 * action that waits is deleted and never sent. A purge waits for one whose write started, because the check of that
 * write needs the connection.
 */
@Component
@RequiredArgsConstructor
public class DeclaredActionPurge implements WorkspacePurgeContributor, WorkspaceBoundPurge, WorkspacePurgeGuard {
    private final DeclaredActions actions;
    private final ActionSettings settings;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        return actions.anyWriteUnderWay(workspaceId)
                ? Optional.of("Hephaestus is writing to a connected tool of this workspace."
                        + " It checks the result by itself, which can take several minutes. Try again after that.")
                : Optional.empty();
    }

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
