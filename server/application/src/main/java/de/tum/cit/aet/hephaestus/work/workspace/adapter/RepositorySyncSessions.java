package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SourceScope;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetFactory;
import java.util.List;
import java.util.Optional;

record RepositorySyncSessions(RepositorySyncScope scope, ActiveConnections sources, ConnectionStatus connectionStatus) {
    List<SyncTarget> targets(SourceScope selected) {
        return scope.allowedMonitors(selected).stream()
                .flatMap(monitor -> SyncTargetFactory.create(monitor, sources, connectionStatus).stream())
                .toList();
    }

    Optional<SyncSession> session(SourceScope selected) {
        var workspace = selected.workspace();
        var source = selected.source();
        String login = source.accountPath();
        if (login == null) return Optional.empty();
        long workspaceId = workspace.id();
        List<SyncTarget> syncTargets = targets(selected);
        // Discovery can take time. Do not start a session if its source changed while we read the monitors.
        if (sources.findActive(workspaceId, source.connectionId())
                .filter(source::equals)
                .isEmpty()) return Optional.empty();
        Long installationId = InstallationFacts.installationOf(source).orElse(null);
        SyncContextProvider.SyncContext syncContext = new SyncContextProvider.SyncContext(
                workspaceId, workspace.slug(), workspace.displayName(), installationId);

        return Optional.of(new SyncSession(
                workspaceId,
                workspace.slug(),
                workspace.displayName(),
                login,
                installationId,
                source.serverUrl(),
                syncTargets,
                syncContext,
                source.connectionId()));
    }
}
