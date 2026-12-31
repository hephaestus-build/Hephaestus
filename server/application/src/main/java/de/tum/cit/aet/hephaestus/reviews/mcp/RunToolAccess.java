package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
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
        long account = SecurityUtils.getCurrentAccountId().orElseThrow();
        return new RunHistory.Reader(workspace.id(), account, null, () -> {
            access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
            return true;
        });
    }
}
