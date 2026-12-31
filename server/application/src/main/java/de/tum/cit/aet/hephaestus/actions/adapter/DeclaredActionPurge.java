package de.tum.cit.aet.hephaestus.actions.adapter;

import de.tum.cit.aet.hephaestus.actions.declared.ActionSettings;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Deletes the proposed actions and the action settings of a purged workspace. A personal space has no settings. An
 * action that waits is deleted and never sent. A purge waits for one whose write started, because the check of that
 * write needs the connection. It is the first guard: a write that ends without proof while the guards run is then found
 * by one of them.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
@RequiredArgsConstructor
public class DeclaredActionPurge implements WorkspacePurgeContributor, WorkspaceBoundPurge, WorkspacePurgeGuard {
    private final DeclaredActions actions;
    private final ActionSettings settings;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        return actions.anyWriteUnderWay(workspaceId)
                ? Optional.of(
                        "Hephaestus started a change in a connected tool, for example a comment, and the tool has not"
                                + " answered yet. Wait a few minutes, then delete the workspace. Hephaestus cannot check the"
                                + " change while silent mode is on or the workspace is suspended.")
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
