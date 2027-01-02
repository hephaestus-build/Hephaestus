package de.tum.cit.aet.hephaestus.context.sync.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueEvidenceVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryStops;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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

    private final IssueEvidenceVersion issueVersions;
    private final ItemIndexService writer;
    private final ItemEventService events;
    private final ApplicationEventPublisher publisher;
    private final TransactionTemplate transactions;

    @EventListener
    @Transactional
    public void onWithdrawn(RepositoryWithdrawnFromWorkspaceEvent event) {
        remove(selections.roots(
                event.workspaceId(), event.connectionId(), event.repositoryIds().toArray(Long[]::new)));
    }

    @EventListener
    @Transactional
    public void onDeletedInTool(RepositoryDeletedInToolEvent event) {
        remove(selections.rootsOnServer(event.workspaceId(), event.connectionId(), event.serverId(), event.nativeId()));
    }

    @EventListener
    @Transactional
    public void onMirrorErased(ScmMirrorErasedEvent event) {
        remove(selections.roots(
                event.workspaceId(), event.connectionId(), event.repositoryIds().toArray(Long[]::new)));
    }

    private void remove(List<ScmItemQueryRepository.Selection> selected) {
        for (var row : selected) {
            if (imports.withdraw(row.source(), row.itemId())) stopIfUnmonitored(row.workspaceId(), row.itemId());
        }
    }

    /** A retained import keeps its history after monitoring stops. Serialize the last two stops on the root. */
    private void stopIfUnmonitored(long workspaceId, long itemId) {
        if (writer.lockIfPresent(workspaceId, itemId).isEmpty()) return;
        if (selections.rootReaders(workspaceId, itemId).stream()
                .noneMatch(
                        reader -> stored.monitors(workspaceId, reader.connectionId(), reader.repositoryId(), false))) {
            stops.stopped(workspaceId, itemId);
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
                else for (var row : held) stopIfUnmonitored(workspaceId, row.itemId());
                continue;
            }
            var repository = access.claim(repositoryId);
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
                        Objects.requireNonNull(providers.get(repository.serverId()))));
            } catch (ItemCaptureException denied) {
                if (denied.code() != ItemCaptureCode.ITEM_NOT_VISIBLE) throw denied;
            }
        }
    }

    public record SharedItemDeleted(long workspaceId, long itemId, FoundBy foundBy) {}

    private void notifyOtherImports(List<String> kinds, long id, EventContext context) {
        for (var item : selections.otherImports(kinds, id)) {
            publisher.publishEvent(new SharedItemDeleted(
                    item.workspaceId(), item.itemId(), context.isWebhook() ? FoundBy.WEBHOOK : FoundBy.SYNC));
        }
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onSharedDeletion(SharedItemDeleted deletion) {
        // The listener inherits the publisher's workspace. Start a separate job in the same organization
        // and keep the publication open until that job commits.
        var organization = OrganizationJobs.requireCurrent();
        try (var jobs = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture.runAsync(
                            () -> organization
                                    .bind()
                                    .run(() -> OrganizationJobs.workspace(deletion.workspaceId())
                                            .run(() -> transactions.executeWithoutResult(
                                                    status -> withdrawDeleted(deletion)))),
                            jobs)
                    .join();
        }
    }

    private void withdrawDeleted(SharedItemDeleted deletion) {
        var copies = selections.missing(deletion.workspaceId(), deletion.itemId());
        boolean withdrawn = false;
        for (var copy : copies) {
            if (imports.withdraw(copy.source(), copy.itemId())) withdrawn = true;
        }
        if (!withdrawn) return;
        var item = copies.getFirst().item();
        // This workspace can no longer pin the issue with its own delivered comments excluded.
        if (item.kind().isIssue())
            events.recordWithheld(
                    item,
                    new ItemEventName(item.kind().value() + ".deleted"),
                    null,
                    deletion.foundBy(),
                    null,
                    null,
                    List.of());
    }

    // The publisher still holds the mirror until synchronous consumers capture its final version.
    @EventListener
    @Transactional
    public void onDeleted(ScmDomainEvent.IssueDeleted event) {
        notifyOtherImports(ScmWorkItemIndex.ISSUES, event.issueId(), event.context());
        for (var item : selections.selected(ScmWorkItemIndex.ISSUES, new Long[] {event.issueId()})) {
            var version = issueVersions.of(item.workspaceId(), event.issueId());
            if (imports.withdraw(item.source(), item.itemId())) {
                writer.record(new ItemEventInput(
                        item.workspaceId(),
                        item.itemId(),
                        new ItemEventName(item.kind() + ".deleted"),
                        version.value(),
                        null,
                        event.context().isWebhook() ? FoundBy.WEBHOOK : FoundBy.SYNC,
                        event.context().actorUserId(),
                        null));
            }
        }
    }

    @EventListener
    @Transactional
    public void onPullRequestDeleted(ScmDomainEvent.PullRequestDeleted event) {
        notifyOtherImports(ScmWorkItemIndex.CHANGES, event.pullRequestId(), event.context());
        for (var item : selections.selected(ScmWorkItemIndex.CHANGES, new Long[] {event.pullRequestId()})) {
            imports.withdraw(item.source(), item.itemId());
        }
    }
}
