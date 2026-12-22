package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
public class PracticeCatalogInstallationManager {
    private final CatalogService catalog;
    private final CatalogLock lock;
    private final WorkspaceQueries workspaces;
    private final WorkspaceCommands workspaceCommands;
    private final PracticeGroupService groups;
    private final PracticeGroupRepository groupRepository;
    private final PracticeService practices;
    private final PracticeRepository practiceRepository;

    public PracticeCatalogInstallationManager(
            CatalogService catalog,
            CatalogLock lock,
            WorkspaceQueries workspaces,
            WorkspaceCommands workspaceCommands,
            PracticeGroupService groups,
            PracticeGroupRepository groupRepository,
            PracticeService practices,
            PracticeRepository practiceRepository) {
        this.catalog = catalog;
        this.lock = lock;
        this.workspaces = workspaces;
        this.workspaceCommands = workspaceCommands;
        this.groups = groups;
        this.groupRepository = groupRepository;
        this.practices = practices;
        this.practiceRepository = practiceRepository;
    }

    /**
     * Runs before the commit of the transaction that creates the workspace, so no workspace commits without its
     * practices. The creation holds the catalog lock, which every workspace shares, only for the copy and the commit.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        installCatalog(event.workspaceId());
    }

    @Transactional
    public void install(Long workspaceId) {
        installCatalog(workspaceId);
    }

    private void installCatalog(Long workspaceId) {
        lock.acquire();
        var workspace = workspaces.findByIdForUpdate(workspaceId).orElseThrow();
        if (workspace.practiceCatalogInstalledAt() != null) return;
        var context = workspace.context();
        var offered = catalog.effectiveCatalog();
        for (var group : offered.installableGroups()) {
            if (!groupRepository.existsByWorkspaceIdAndSlug(workspaceId, group.slug()))
                groups.createGroupFromCatalog(context, group.slug(), group.effective(), group.position());
        }
        for (var practice : offered.installablePractices()) {
            if (!practiceRepository.existsByWorkspaceIdAndSlug(workspaceId, practice.slug()))
                practices.createPracticeFromCatalog(context, practice.slug(), practice.effective());
        }
        workspaceCommands.markPracticeCatalogInstalled(workspaceId, Instant.now());
    }
}
