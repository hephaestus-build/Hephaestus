package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceTransitions;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AccountWorkspacesAdapter implements AccountWorkspaces {
    private final WorkspaceRepository workspaces;
    private final EntityManager entityManager;
    private final WorkspaceTransitions transitions;

    @Override
    public boolean close(long workspaceId) {
        var workspace = lock(workspaceId);
        boolean changed = transitions.close(workspace);
        workspaces.save(workspace);
        return changed;
    }

    private Workspace lock(long workspaceId) {
        return workspaces.findByIdForUpdate(workspaceId).map(this::current).orElseThrow();
    }

    /** The lock can come after a wait. If the transaction read the workspace before it, the entity is still the old one. */
    private Workspace current(Workspace locked) {
        entityManager.refresh(locked);
        return locked;
    }
}
