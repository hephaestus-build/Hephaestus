package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/** The steps that every provider's manual Add shares: ask with the workspace's own credential, lock, and grant. */
@Component
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class ManualMonitorGrants {
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryMonitorSources monitorSources;
    private final ConnectionLocks connections;
    private final ApplicationEventPublisher eventPublisher;
    private final Map<IntegrationKind, RepositoryIdentityLookup> repositoryIdentityLookups;

    ManualMonitorGrants(
            RepositoryMonitorCommands monitorCommands,
            RepositoryMonitorSources monitorSources,
            ConnectionLocks connections,
            ApplicationEventPublisher eventPublisher,
            List<RepositoryIdentityLookup> repositoryIdentityLookupList) {
        this.monitorCommands = monitorCommands;
        this.monitorSources = monitorSources;
        this.connections = connections;
        this.eventPublisher = eventPublisher;
        Map<IntegrationKind, RepositoryIdentityLookup> identityLookupMap = new HashMap<>();
        for (RepositoryIdentityLookup lookup : repositoryIdentityLookupList) {
            identityLookupMap.put(lookup.kind(), lookup);
        }
        this.repositoryIdentityLookups = identityLookupMap;
    }

    /**
     * The repository at {@code nameWithOwner} as its provider reports it to this workspace's own credential. A mirror
     * another workspace stored on the same origin is shared data, never this workspace's authority to read it.
     */
    public RepositoryIdentity confirmWithOwnCredential(
            ConnectionFencingToken grant,
            SyncedWorkspace workspace,
            String nameWithOwner,
            @Nullable Long expectedNativeId) {
        RepositoryIdentityLookup lookup = repositoryIdentityLookups.get(grant.kind());
        if (lookup == null) throw new RepositoryProviderNotConnectedException(workspace.slug());
        return lookup.resolve(workspace.id(), grant, nameWithOwner)
                .filter(reported -> nameWithOwner.equalsIgnoreCase(reported.fullPath()))
                .filter(reported -> expectedNativeId == null || expectedNativeId == reported.nativeId())
                .orElseThrow(() -> new EntityNotFoundException("Repository", nameWithOwner));
    }

    /** Reject a reconnect or a changed credential, even if the same row still owns the repository. */
    public LockedConnection lockAnsweringConnection(long workspaceId, ConnectionFencingToken grant) {
        return connections.hold(workspaceId, grant).orElseThrow(RepositorySelectionChangedException::new);
    }

    /** Adds the monitor inside the caller's transaction and announces what it reads. */
    public RepositoryToMonitor grant(long workspaceId, long connectionId, String nameWithOwner, long nativeId) {
        RepositoryToMonitor saved;
        try {
            saved = monitorCommands.add(workspaceId, connectionId, nameWithOwner, nativeId);
        } catch (DataIntegrityViolationException exception) {
            if (DataIntegrityViolationConstraints.hasName(exception, "uk_monitor_path")
                    || DataIntegrityViolationConstraints.hasName(exception, "uk_monitor_native")) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner, exception);
            }
            throw exception;
        }
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspaceId, connectionId, monitorSources.sourceRepositoryIds(saved.getId())));
        return saved;
    }
}
