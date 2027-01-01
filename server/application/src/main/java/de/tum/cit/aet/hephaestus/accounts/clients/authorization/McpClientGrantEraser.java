package de.tum.cit.aet.hephaestus.accounts.clients.authorization;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpClientGrantErasure;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class McpClientGrantEraser implements McpClientGrantErasure {
    private final McpClientGrantRepository grants;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseWorkspace(long workspaceId) {
        grants.deleteAllByWorkspaceId(workspaceId);
    }
}
