package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettings;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsRepository;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class PracticeCatalogInstallationManager {
    private final CatalogService catalog;
    private final CatalogLock lock;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final PracticeSettingsRepository settings;
    private final PracticeGroupService groups;
    private final PracticeGroupRepository groupRepository;
    private final PracticeService practices;
    private final PracticeRepository practiceRepository;
    private final WorkflowVersionService workflows;

    public PracticeCatalogInstallationManager(
            CatalogService catalog,
            CatalogLock lock,
            WorkspaceQueries workspaces,
            OwnerScope owners,
            PracticeSettingsRepository settings,
            PracticeGroupService groups,
            PracticeGroupRepository groupRepository,
            PracticeService practices,
            PracticeRepository practiceRepository,
            WorkflowVersionService workflows) {
        this.catalog = catalog;
        this.lock = lock;
        this.workspaces = workspaces;
        this.owners = owners;
        this.settings = settings;
        this.groups = groups;
        this.groupRepository = groupRepository;
        this.practices = practices;
        this.practiceRepository = practiceRepository;
        this.workflows = workflows;
    }

    /**
     * Runs before the commit of the transaction that creates the workspace, so no workspace commits without its
     * settings row and its practices. The creation holds the catalog lock, which every workspace shares, only for the
     * copy and the commit.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        installCatalog(event.workspaceId(), true);
    }

    @Transactional
    public void install(Long workspaceId) {
        installCatalog(workspaceId, false);
    }

    private void installCatalog(Long workspaceId, boolean newWorkspace) {
        lock.acquire();
        var context = workspaces.findByIdForUpdate(workspaceId).orElseThrow().context();
        owners.ofWorkspaceJob(workspaceId);
        boolean newTeamWorkspace = newWorkspace && context.kind() == WorkspaceKind.TEAM;
        var stored = settings.findByWorkspaceId(workspaceId)
                .orElseGet(() -> settings.save(
                        newTeamWorkspace
                                ? PracticeSettings.forNewTeamWorkspace(workspaceId)
                                : new PracticeSettings(workspaceId)));
        if (stored.getCatalogInstalledAt() != null) return;
        workflows.installShipped(workspaceId);
        var offered = catalog.effectiveCatalog();
        for (var group : offered.installableGroups()) {
            if (!groupRepository.existsByWorkspaceIdAndSlug(workspaceId, group.slug()))
                groups.createGroupFromCatalog(context, group.slug(), group.effective(), group.position());
        }
        for (var practice : offered.installablePractices()) {
            if (!practiceRepository.existsByWorkspaceIdAndSlug(workspaceId, practice.slug()))
                practices.createPracticeFromCatalog(context, practice.slug(), practice.effective());
        }
        stored.catalogInstalled(Instant.now());
    }
}
