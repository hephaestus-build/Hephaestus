package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RemovedRepositoryWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncSourceRequests;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.micrometer.common.util.StringUtils;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Manages workspace-repository mapping configuration")
public class WorkspaceRepositoryMonitorService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceRepositoryMonitorService.class);

    private final PrivacyJournal journal;
    private final WorkspaceLocks workspaceLocks;

    private final WorkspaceLookup workspaceLookup;
    private final RepositoryMonitors monitors;
    private final UnusedRepositories unusedRepositories;
    private final IdentityProviderLookup identityProviders;

    private final WorkspaceScopeFilter workspaceScopeFilter;

    private final ApplicationEventPublisher eventPublisher;

    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final ProjectStops stops;
    private final InstallationConnections installations;
    private final TransactionTemplate transactionTemplate;
    private final ManualRepositoryMonitorService manualAdds;
    private final ConversationContextLocks context;
    private final ObjectProvider<RemovedRepositoryWork> derived;

    private enum End {
        /** A GitLab Stop keeps the work that the workspace indexed, and what Hephaestus made from it. */
        STOPPED,
        REMOVED_BY_ADMIN,
        /** The tool no longer gives it to the workspace, and can give it again. What Hephaestus made from it stays. */
        GONE_AT_TOOL
    }

    public void addRepositoryToMonitor(String slug, long connectionId, String nameWithOwner)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        addRepositoryToMonitor(slug, connectionId, nameWithOwner, null);
    }

    /**
     * @param expectedNativeId the repository that the admin chose; another one at this path is refused. Null if the path
     *     alone names it
     */
    public void addRepositoryToMonitor(
            String slug, long connectionId, String nameWithOwner, @Nullable Long expectedNativeId)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        SyncedWorkspace workspace = requireWorkspace(slug);
        RepositoryMonitor monitor = manualAdds.add(workspace, connectionId, nameWithOwner, expectedNativeId);
        log.info(
                "Added repository to monitor: nameWithOwner={}, workspaceId={}",
                LoggingUtils.sanitizeForLog(nameWithOwner),
                workspace.id());
        announceRepositoryMonitor(workspace, monitor, false);
    }

    public void removeRepositoryFromMonitor(String slug, long connectionId, String nameWithOwner)
            throws EntityNotFoundException {
        removeRepositoryFromMonitor(slug, connectionId, nameWithOwner, null);
    }

    /**
     * @param expectedMonitorId the selection that the admin decided on; a later one of the same path is refused. Null if
     *     any current one may go
     */
    public void removeRepositoryFromMonitor(
            String slug, long connectionId, String nameWithOwner, @Nullable Long expectedMonitorId)
            throws EntityNotFoundException {
        transactionTemplate.executeWithoutResult(status -> {
            SyncedWorkspace workspace = requireWorkspace(slug);

            var source = sources.findActive(workspace.id(), connectionId)
                    .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
            if (locks.hold(workspace.id(), source.fencingToken()).isEmpty()) {
                throw new RepositoryProviderNotConnectedException(slug);
            }
            boolean retainIndex = stops.kind().equals(source.kind());
            if (source.authMode() == AuthMode.INSTALLATION_APP) {
                throw new RepositoryManagementNotAllowedException(slug);
            }

            // Read after the connection lock, so a monitor that a concurrent discovery added while Stop waited is seen.
            RepositoryMonitor stopping = monitors.findAt(workspace.id(), source.connectionId(), nameWithOwner)
                    .orElse(null);

            if (stopping == null) {
                log.debug(
                        "Skipped repository monitor removal: reason=notMonitored,"
                                + " nameWithOwner={}, workspaceId={}",
                        LoggingUtils.sanitizeForLog(nameWithOwner),
                        workspace.id());
                throw new EntityNotFoundException("Repository", nameWithOwner);
            }
            if (expectedMonitorId != null && expectedMonitorId != stopping.id()) {
                throw new RepositorySelectionChangedException();
            }

            log.info(
                    "Removed repository from monitor: nameWithOwner={}, workspaceId={}",
                    LoggingUtils.sanitizeForLog(nameWithOwner),
                    workspace.id());

            MonitorRemoval removal = removalOf(stopping);
            unusedRepositories.lockForRemoval(removal.repositoryIds());
            if (!retainIndex) {
                context.exclude(List.of(workspace.id()));
            } else if (!stops.stop(workspace.id(), connectionId, stopping.nativeId(), UUID.randomUUID())) {
                throw new RepositoryProviderNotConnectedException(slug);
            }
            // A Stop keeps the work the workspace indexed; Remove on the stopped project releases it.
            deleteRepositoryMonitor(workspace.id(), removal, retainIndex ? End.STOPPED : End.REMOVED_BY_ADMIN);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        });
    }

    /**
     * Stops a repository that the tool deleted, also if the workspace is suspended, and erases the words of its work. A
     * workspace that stopped it before has only the words left.
     *
     * @param serverId the server of the repository, or null if none is stored, and then no words of it are stored
     */
    @Transactional
    public void removeDeletedRepository(long workspaceId, long connectionId, @Nullable Long serverId, long nativeId) {
        // Another tool can have a repository with the same ID.
        if (serverId == null || workspaceLocks.lock(workspaceId).isEmpty()) return;
        var source = sources.findActive(workspaceId, connectionId)
                .filter(active -> identityProviders
                        .findId(active.kind().scmProviderType(), active.serverUrl())
                        .filter(serverId::equals)
                        .isPresent())
                .orElse(null);
        if (source == null || locks.hold(workspaceId, source.fencingToken()).isEmpty()) return;
        removeMonitors(
                workspaceId,
                monitors.find(workspaceId, source.connectionId(), nativeId).stream()
                        .map(this::removalOf)
                        .toList());
        eventPublisher.publishEvent(new RepositoryDeletedInToolEvent(workspaceId, serverId, nativeId));
    }

    /** A removal keeps the native repository id carried by the payload; null only for a payload that omitted it. */
    public record RepositoryRemoval(@Nullable Long nativeId, String nameWithOwner) {}

    /**
     * Provider events preserve the native identity; a reused path is not the removed repository. A removal for an
     * installation that the workspace no longer uses changes nothing. The erasure of the ended connection takes the
     * repository later, or the first sync of the next connection removes what its installation does not cover.
     */
    @Transactional
    public void removeRepositoryMonitorsForInstallation(
            long targetWorkspace, long connectionId, long installationId, List<RepositoryRemoval> repositories) {
        // It can be suspended: the inbox does not keep an event of the installation for the resume. A purged one has no
        // active installation, which the fence below needs.
        var workspaceOpt = workspaceLocks.lock(targetWorkspace);
        if (workspaceOpt.isEmpty()) {
            return;
        }
        SyncedWorkspace workspace = workspaceOpt.get();
        Long workspaceId = workspace.id();
        Set<Long> nativeIds = new LinkedHashSet<>();
        for (var repository : repositories) {
            Long nativeId = repository.nativeId();
            // A path can have been reused since the event. An omitted ID cannot authorize removal.
            if (nativeId == null) {
                log.warn(
                        "Skipped repository removal: reason=missingNativeId, installationId={}, workspaceId={},"
                                + " repoName={}",
                        installationId,
                        workspaceId,
                        LoggingUtils.sanitizeForLog(repository.nameWithOwner()));
            } else {
                nativeIds.add(nativeId);
            }
        }
        if (nativeIds.isEmpty()) {
            return;
        }
        // The workspace may only have used this installation before, and another one may own its monitors now.
        var installation = installations.fenceActiveInstallation(workspaceId, connectionId, installationId);
        if (installation.isEmpty()) {
            log.info(
                    "Skipped repository removal: reason=installationNotConnected, installationId={}, workspaceId={}",
                    installationId,
                    workspaceId);
            return;
        }
        List<MonitorRemoval> removals = nativeIds.stream()
                .flatMap(nativeId ->
                        monitors.find(workspaceId, installation.orElseThrow().connectionId(), nativeId).stream())
                .map(this::removalOf)
                .toList();
        if (removals.size() < nativeIds.size()) {
            log.debug(
                    "Skipped repository removals: reason=notMonitored, workspaceId={}, count={}",
                    workspaceId,
                    nativeIds.size() - removals.size());
        }
        removeMonitors(workspaceId, removals);
    }

    private record MonitorRemoval(long monitorId, long connectionId, List<Long> repositoryIds) {}

    private MonitorRemoval removalOf(RepositoryMonitor monitor) {
        long monitorId = monitor.id();
        return new MonitorRemoval(monitorId, monitor.connectionId(), monitors.removalRepositoryIds(monitorId));
    }

    /** A caller passes all removals of its transaction in one call: {@link UnusedRepositories#lockForRemoval}. */
    private void removeMonitors(long workspaceId, List<MonitorRemoval> removals) {
        unusedRepositories.lockForRemoval(removals.stream()
                .flatMap(removal -> removal.repositoryIds().stream())
                .toList());
        for (MonitorRemoval removal : removals) {
            deleteRepositoryMonitor(workspaceId, removal, End.GONE_AT_TOOL);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        }
    }

    @Transactional
    public Optional<SyncedWorkspace> removeAllRepositoriesFromMonitor(
            long targetWorkspace, long connectionId, long installationId, boolean deleteRepositories) {
        var workspaceOpt = workspaceLocks.lockActive(targetWorkspace);
        workspaceOpt.ifPresent(workspace -> installations
                .fenceActiveInstallation(workspace.id(), connectionId, installationId)
                .ifPresent(grant -> {
                    var removals = monitors.ofWorkspace(workspace.id()).stream()
                            .filter(monitor -> monitor.connectionId() == grant.connectionId())
                            .map(this::removalOf)
                            .toList();
                    if (deleteRepositories) {
                        removeMonitors(workspace.id(), removals);
                    } else {
                        removals.forEach(removal -> deleteRepositoryMonitor(workspace.id(), removal, End.GONE_AT_TOOL));
                    }
                }));
        return workspaceOpt;
    }

    /** The caller holds the workspace and connection locks. */
    public void removeUnlisted(long workspaceId, List<RepositoryMonitor> unlisted) {
        removeMonitors(workspaceId, unlisted.stream().map(this::removalOf).toList());
    }

    private void persistRepositoryMonitor(
            SyncedWorkspace workspace, long connectionId, String nameWithOwner, long nativeId, boolean deferSync) {
        RepositoryMonitor monitor = monitors.add(workspace.id(), connectionId, nameWithOwner, nativeId);
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspace.id(), connectionId, monitors.repositoryIds(monitor.id())));
        announceRepositoryMonitor(workspace, monitor, deferSync);
    }

    private void announceRepositoryMonitor(SyncedWorkspace workspace, RepositoryMonitor monitor, boolean deferSync) {
        if (deferSync) {
            log.debug(
                    "Persisted repository with deferred sync: repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.path()));
            return;
        }
        var source = sources.findActive(monitor.workspaceId(), monitor.connectionId())
                .orElse(null);
        if (source != null && workspaceScopeFilter.isRepositoryAllowed(monitor.path())) {
            eventPublisher.publishEvent(
                    new SyncSourceRequests.SourceAdded(workspace.id(), source.connectionId(), source.kind()));
        } else {
            log.debug(
                    "Persisted repository without sync: reason=filteredByScope, repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.path()));
        }
    }

    private void deleteRepositoryMonitor(long workspaceId, MonitorRemoval removal, End end) {
        long monitorId = removal.monitorId();
        monitors.remove(workspaceId, monitorId);
        if (end != End.STOPPED) {
            Map<String, Object> refs = new HashMap<>(Map.of("workspaceId", workspaceId, "monitorId", monitorId));
            if (end == End.REMOVED_BY_ADMIN)
                derived.getObject()
                        .erase(workspaceId, removal.connectionId(), removal.repositoryIds())
                        .ifPresent(through -> refs.put("copiesErasedThrough", through));
            journal.record(PrivacyJournalKind.REPOSITORY_REMOVED, refs);
        }
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspaceId, removal.connectionId(), removal.repositoryIds(), end == End.STOPPED));
    }

    /**
     * Callers hold the workspace lock and have recorded the snapshot on the mirrored repository. The
     * provider-stable id finds the monitor. The monitor takes the installation's path when no other monitor holds it.
     */
    public void ensureMonitor(
            SyncedWorkspace workspace, long connectionId, long nativeId, String nameWithOwner, boolean deferSync) {
        Long workspaceId = workspace.id();
        var existing = monitors.find(workspaceId, connectionId, nativeId);
        if (existing.isEmpty()) {
            if (monitors.findAt(workspaceId, connectionId, nameWithOwner).isPresent()) {
                log.warn(
                        "Skipped repository monitor: reason=nameHeldByAnotherMonitor, workspaceId={}, nativeId={}",
                        workspaceId,
                        nativeId);
                return;
            }
            persistRepositoryMonitor(workspace, connectionId, nameWithOwner, nativeId, deferSync);
            return;
        }

        RepositoryMonitor monitor = existing.get();
        boolean renamed = !nameWithOwner.equals(monitor.path());
        if (renamed
                && monitors.findAt(workspaceId, connectionId, nameWithOwner)
                        .filter(other -> other.id() != monitor.id())
                        .isPresent()) {
            log.warn(
                    "Skipped repository monitor re-key: reason=nameHeldByAnotherMonitor, workspaceId={},"
                            + " syncTargetId={}, nativeId={}",
                    workspaceId,
                    monitor.id(),
                    nativeId);
            renamed = false;
        }
        if (renamed) {
            log.info(
                    "Re-keyed repository monitor to the installation's path: workspaceId={}, syncTargetId={},"
                            + " oldName={}, newName={}",
                    workspaceId,
                    monitor.id(),
                    LoggingUtils.sanitizeForLog(monitor.path()),
                    LoggingUtils.sanitizeForLog(nameWithOwner));
            monitors.rename(workspaceId, monitor.id(), nameWithOwner);
        }
        eventPublisher.publishEvent(new MonitoredRepositoriesConfirmedEvent(
                workspaceId, connectionId, monitors.repositoryIds(monitor.id())));
    }

    private SyncedWorkspace requireWorkspace(String slug) {
        if (StringUtils.isBlank(slug)) {
            throw new IllegalArgumentException("Workspace slug must not be blank.");
        }
        return workspaceLookup.findBySlug(slug).orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
    }
}
