package de.tum.cit.aet.hephaestus.context.commands.adapter;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionSettings;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.UnsettledComments;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Deletes the proposed actions and the action settings of a purged workspace. A personal space has no settings. An
 * action that waits is deleted and never sent. A purge waits while an attempt may be writing one. It counts one whose
 * write started and has no outcome yet; the owner of a comment counts the one that ended without proof.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
@RequiredArgsConstructor
public class DeclaredActionPurge
        implements WorkspacePurgeContributor, WorkspaceBoundPurge, WorkspacePurgeGuard, UnsettledComments {
    private final DeclaredActions actions;
    private final ActionSettings settings;
    private final ObjectProvider<ActionExecutor> executor;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        return actions.anyWriteRuns(workspaceId)
                ? Optional.of(
                        "Hephaestus is making a change in a connected tool, for example a comment, and the tool has"
                                + " not answered yet. Wait a few minutes, then delete the workspace.")
                : Optional.empty();
    }

    @Override
    public void lookOnce(long workspaceId) {
        executor.ifAvailable(
                outbox -> outbox.runWaiting(workspaceId, List.of(DeclaredActions.outboxPrefix(workspaceId))));
    }

    @Override
    public int count(long workspaceId) {
        return actions.countStartedWrites(workspaceId);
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
