package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.event.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmRepositoryItemLifecycle {
    private final ItemIndexService writer;
    private final RepositoryRepository repositories;
    private final ScmRepositoryAccess access;
    private final ScmWorkItemIndex work;
    private final ScmItemSourceQuery queries;
    private final Clock clock;

    /** Removing the repository item alone would leave the work under it, with the words it retained. */
    @EventListener
    @Transactional
    public void onWithdrawn(RepositoryWithdrawnFromWorkspaceEvent event) {
        removeWithWork(event.workspaceId(), event.repositoryIds());
    }

    @EventListener
    @Transactional
    public void onDeletedInTool(RepositoryDeletedInToolEvent event) {
        removeWithWork(event.workspaceId(), event.repositoryIds());
    }

    private void removeWithWork(long workspaceId, List<Long> repositoryIds) {
        for (long repositoryId : repositoryIds) {
            writer.findSource(workspaceId, ScmItemEvents.REPOSITORY.value(), repositoryId)
                    .ifPresent(item -> {
                        removeBelow(workspaceId, item.itemId());
                        writer.remove(workspaceId, item.itemId(), clock.instant());
                    });
        }
    }

    private void removeBelow(long workspaceId, long parentId) {
        for (long child : writer.childIds(workspaceId, parentId)) {
            removeBelow(workspaceId, child);
            writer.remove(workspaceId, child, clock.instant());
        }
    }

    @EventListener
    @Transactional
    public void onMonitoringChanged(RepositoryMonitoringChangedEvent event) {
        index(event.workspaceId(), event.repositoryIds(), event.retainIndex());
    }

    /** The first sync stores the repository after its monitor, so this is where its item appears. */
    @EventListener
    @Transactional
    public void onMonitoringConfirmed(MonitoredRepositoriesConfirmedEvent event) {
        index(event.workspaceId(), event.repositoryIds(), false);
    }

    private void index(long workspaceId, List<Long> repositoryIds, boolean retainIndex) {
        var monitored = new ArrayList<Repository>();
        for (long repositoryId : repositoryIds.stream().distinct().sorted().toList()) {
            if (!repositories.isMonitored(workspaceId, repositoryId)) {
                if (retainIndex) continue;
                writer.findSource(workspaceId, ScmItemEvents.REPOSITORY.value(), repositoryId)
                        .ifPresent(item -> writer.remove(workspaceId, item.itemId(), clock.instant()));
                continue;
            }
            repositories.claimForIndex(repositoryId);
            var repository = repositories.findById(repositoryId).orElseThrow();
            // Empty when a removal committed since the check above. It has already unindexed the repository.
            if (queries.claimMonitoringWorkspaces(repository.getNameWithOwner(), workspaceId)
                    .isEmpty()) continue;
            monitored.add(repository);
        }
        var providers = access.providersFor(monitored);
        for (var repository : monitored) {
            long repositoryId = repository.getId();
            try {
                access.authorize(
                        workspaceId, repository, Objects.requireNonNull(providers.get(repository.getProviderId())));
            } catch (ItemCaptureException denied) {
                if (denied.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) continue;
                throw denied;
            }
            var item = writer.upsert(
                    new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repositoryId, null, null));
            writer.restore(workspaceId, item.itemId());
            work.reconcile(item);
        }
    }
}
