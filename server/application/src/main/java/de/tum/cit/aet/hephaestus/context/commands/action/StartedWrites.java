package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.UnsettledComments;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The changes in the tools that started and have no outcome yet. A purge waits while an attempt may be writing one, and
 * counts the rest: a closed workspace opens no connection of an integration, so nobody can look for them. It is the
 * first guard, so a change that ends without proof while the guards run is then counted by its owner.
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
@RequiredArgsConstructor
class StartedWrites implements WorkspacePurgeGuard, UnsettledComments {
    private final AgentActionRepository actions;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        return actions.integrationWriteRuns(workspaceId)
                ? Optional.of(
                        "Hephaestus is making a change in a connected tool, for example a comment, and the tool has"
                                + " not answered yet. Wait a few minutes, then delete the workspace.")
                : Optional.empty();
    }

    @Override
    public int count(long workspaceId) {
        return actions.countStartedIntegrationWrites(workspaceId);
    }
}
