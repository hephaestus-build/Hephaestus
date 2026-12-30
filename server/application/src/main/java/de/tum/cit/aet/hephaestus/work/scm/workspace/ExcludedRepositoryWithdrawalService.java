package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryHoldings;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryExcludedFromWorkspacesEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** Withdraws a newly excluded repository from each workspace independently. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Finds holders and monitors across workspaces and rechecks each exclusion under the workspace lock")
public class ExcludedRepositoryWithdrawalService {
    private static final Logger log = LoggerFactory.getLogger(ExcludedRepositoryWithdrawalService.class);

    private final RepositoryMonitorQuery monitors;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup identityProviders;
    private final ItemIndexService items;
    private final RepositoryHoldings activity;
    private final WorkspaceQueries workspaces;
    private final WorkspaceScopeFilter scopeFilter;
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;
    private final WorkspaceRepositoryMonitorService repositoryMonitors;
    private final TransactionTemplate transactionTemplate;

    /**
     * Takes an excluded repository out of every workspace with what they hold of it. Another repository that has its
     * name, or its ID at another provider, stays with its workspace.
     */
    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onExcludedFromWorkspaces(RepositoryExcludedFromWorkspacesEvent event) {
        // Each workspace in its own transaction: one that fails must not keep the repository in all the others.
        var provider = identityProviders.findId(
                IdentityProviderType.valueOf(event.kind().name()), event.serverUrl());
        if (provider.isEmpty()) return;
        int failed = withdrawHoldings(event, provider.get());
        for (long workspaceId : monitors.workspacesMonitoring(provider.get(), event.nativeId())) {
            try {
                ownTransaction()
                        .executeWithoutResult(
                                status -> repositoryMonitors.withdrawExcludedRepository(workspaceId, event));
            } catch (RuntimeException failure) {
                failed++;
                log.error(
                        "Could not remove an excluded repository from a workspace: workspaceId={}, errorType={}",
                        workspaceId,
                        failure.getClass().getSimpleName());
            }
        }
        if (failed > 0) {
            throw new IllegalStateException("An excluded repository stayed in " + failed + " workspace(s)");
        }
    }

    /**
     * Stopping a monitor keeps the workspace's Activity and the work under the removed repository item, so monitors
     * alone do not find every holder. The rows are those of the event's own provider, so each proves where it came
     * from, also in a workspace whose source is another provider now. This runs before the monitors go, because the
     * last one deletes the mirror row, and Activity then loses the repository id that finds it.
     */
    private int withdrawHoldings(RepositoryExcludedFromWorkspacesEvent event, long providerId) {
        List<Long> repositoryIds = repositories.findIdsByProvider(providerId, Set.of(event.nativeId()));
        if (repositoryIds.isEmpty()) return 0;
        SortedSet<Long> holders =
                new TreeSet<>(items.workspacesHoldingSources(ScmItemEvents.REPOSITORY.value(), repositoryIds));
        holders.addAll(activity.workspacesHolding(repositoryIds));
        int failed = 0;
        for (long workspaceId : holders) {
            try {
                ownTransaction().executeWithoutResult(status -> {
                    if (workspaces.findByIdForUpdate(workspaceId).isEmpty()) return;
                    // Asked again under the workspace lock: the destination may have been replaced since.
                    if (!stillExcluded(scopeFilter, event)) return;
                    eventPublisher.publishEvent(new RepositoryWithdrawnFromWorkspaceEvent(workspaceId, repositoryIds));
                    for (long repositoryId : repositoryIds) {
                        journal.record(
                                PrivacyJournalKind.REPOSITORY_REMOVED,
                                Map.of("workspaceId", workspaceId, "repositoryId", repositoryId));
                    }
                    log.info("Removed what a workspace kept of an excluded repository: workspaceId={}", workspaceId);
                });
            } catch (RuntimeException failure) {
                failed++;
                log.error(
                        "Could not remove what a workspace kept of an excluded repository: workspaceId={},"
                                + " errorType={}",
                        workspaceId,
                        failure.getClass().getSimpleName());
            }
        }
        return failed;
    }

    static boolean stillExcluded(WorkspaceScopeFilter filter, RepositoryExcludedFromWorkspacesEvent event) {
        return filter.exclusionsOf(event.nativeId()).stream()
                .anyMatch(excluded -> excluded.kind().equals(event.kind())
                        && ScmOrigin.same(excluded.serverUrl(), event.serverUrl()));
    }

    /** A transaction of its own, even when a caller publishes the event inside one. */
    private TransactionTemplate ownTransaction() {
        var own = new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager()));
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return own;
    }
}
