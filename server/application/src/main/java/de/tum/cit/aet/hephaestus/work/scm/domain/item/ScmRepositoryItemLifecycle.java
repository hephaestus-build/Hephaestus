package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryStops;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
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
    private final StoredWorkReader stored;
    private final ScmRepositoryAccess access;
    private final ScmWorkItemIndex work;
    private final RepositoryStops stops;
    private final ScmItemQueryRepository selections;
    private final ItemImports imports;

    @EventListener
    @Transactional
    public void onWithdrawn(RepositoryWithdrawnFromWorkspaceEvent event) {
        remove(selections.roots(
                event.workspaceId(), event.connectionId(), event.repositoryIds().toArray(Long[]::new)));
    }

    @EventListener
    @Transactional
    public void onDeletedInTool(RepositoryDeletedInToolEvent event) {
        remove(selections.rootsOnServer(
                event.workspaceId(), event.connectionId(), event.providerId(), event.nativeId()));
    }

    @EventListener
    @Transactional
    public void onMirrorErased(ScmMirrorErasedEvent event) {
        remove(selections.roots(
                event.workspaceId(), event.connectionId(), event.repositoryIds().toArray(Long[]::new)));
    }

    private void remove(List<ScmItemQueryRepository.Selection> selected) {
        for (var row : selected) {
            if (imports.withdraw(row.source(), row.itemId())
                    && selections
                            .readers(row.workspaceId(), List.of(row.itemId()))
                            .isEmpty()) stops.stopped(row.workspaceId(), row.itemId());
        }
    }

    @EventListener
    @Transactional
    public void onMonitoringChanged(RepositoryMonitoringChangedEvent event) {
        index(event.workspaceId(), event.connectionId(), event.repositoryIds(), event.retainIndex());
    }

    /** The first sync stores the repository after its monitor, so this is where its item appears. */
    @EventListener
    @Transactional
    public void onMonitoringConfirmed(MonitoredRepositoriesConfirmedEvent event) {
        index(event.workspaceId(), event.connectionId(), event.repositoryIds(), false);
    }

    private void index(long workspaceId, long connectionId, List<Long> repositoryIds, boolean retainIndex) {
        var monitored = new ArrayList<StoredRepository>();
        for (long repositoryId : repositoryIds.stream().distinct().sorted().toList()) {
            if (!stored.monitors(workspaceId, connectionId, repositoryId, false)) {
                var held = selections.roots(workspaceId, connectionId, new Long[] {repositoryId});
                if (!retainIndex) remove(held);
                else
                    for (var row : held) {
                        if (stored.claimReaders(access.require(repositoryId), workspaceId)
                                .isEmpty()) stops.stopped(workspaceId, row.itemId());
                    }
                continue;
            }
            stored.claimForIndex(repositoryId);
            var repository = access.require(repositoryId);
            // Empty when a removal committed since the check above. It has already unindexed the repository.
            if (!stored.claimReaders(repository, workspaceId)
                    .contains(new ToolStoredRepositories.Reader(workspaceId, connectionId))) continue;
            monitored.add(repository);
        }
        var providers = access.providersFor(monitored);
        for (var repository : monitored) {
            try {
                work.reconcile(work.select(
                        workspaceId,
                        connectionId,
                        repository,
                        Objects.requireNonNull(providers.get(repository.providerId()))));
            } catch (ItemCaptureException denied) {
                if (denied.code() != ItemCaptureCode.ITEM_NOT_VISIBLE) throw denied;
            }
        }
    }
}
