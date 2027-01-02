package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistory;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@RequiredArgsConstructor
class RunToolAccess {
    private final McpWriteAccess access;

    RunHistory.Reader reader() {
        var workspace = WorkspaceContextHolder.getContext();
        var act = PersonAct.fromPrincipal();
        return RunHistory.Reader.of(workspace.id(), act, false, () -> {
            access.requireCurrentAdmin(workspace.id(), workspace.slug(), act.requireSelf());
            return true;
        });
    }
}
