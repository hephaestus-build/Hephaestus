package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceWorkEnding;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class ClosedWorkspaceErasureAdapter implements ClosedWorkspaceErasure {
    private final WorkspaceRepository workspaces;
    private final WorkspaceLifecycleService lifecycle;
    private final WorkspaceRoots.Organizations links;

    /** Empty in a role that ends no work. */
    private final List<WorkspaceWorkEnding> workEndings;

    private final TransactionTemplate transactions;

    public ClosedWorkspaceErasureAdapter(
            WorkspaceRepository workspaces,
            WorkspaceLifecycleService lifecycle,
            WorkspaceRoots.Organizations links,
            List<WorkspaceWorkEnding> workEndings,
            PlatformTransactionManager transactionManager) {
        this.workspaces = workspaces;
        this.lifecycle = lifecycle;
        this.links = links;
        this.workEndings = workEndings;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DueErasure> due(Instant now) {
        return SyncedWorkspacesAdapter.synced(workspaces.findDueForErasure(now), links).stream()
                .map(workspace -> new DueErasure(workspace.id(), workspace.organizationId()))
                .toList();
    }

    /**
     * Work that still waits in the workspace ends first, after its own commit. The purge guards can thus refuse this
     * call and admit a later one.
     */
    @Override
    public boolean eraseIfDue(long workspaceId, Instant now) {
        transactions.executeWithoutResult(status -> workspaces
                .findByIdForUpdate(workspaceId)
                .filter(workspace -> workspace.dueForErasure(now))
                .ifPresent(workspace -> workEndings.forEach(ending -> ending.endWork(workspaceId))));
        return lifecycle.eraseClosedWorkspace(workspaceId, now);
    }
}
