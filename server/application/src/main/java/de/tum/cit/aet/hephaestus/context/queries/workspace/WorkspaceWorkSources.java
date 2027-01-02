package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CollectionReadiness;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceSetupDTO.WorkSourceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.RecordedSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.SourceState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceWorkSources {
    private final ActiveConnections scm;
    private final ConnectionStatus connectionStatus;
    private final ConnectedProvider connections;
    private final RepositoryMonitors monitors;
    private final ReviewedMonitors reviewed;
    private final CollectionReadiness collections;
    private final MessageTeams teams;
    private final MessageRequests messages;
    private final List<ConnectionSyncStateProvider> states;
    private final BoardSubmissions submissions;

    /** An administrator sees the submission policy. No submission or personal choice enters this read. */
    public WorkspaceSetupDTO setup(long workspaceId) {
        var sources = new ArrayList<WorkSourceDTO>();
        var recorded = connections.sourceStates(workspaceId);
        var remaining = new LinkedHashMap<Long, RecordedSource>();
        recorded.forEach(row -> remaining.put(row.id(), row));
        var active = scm.activeSources(workspaceId);
        if (!active.isEmpty()) {
            var byConnection = monitors.ofWorkspace(workspaceId).stream()
                    .collect(Collectors.groupingBy(RepositoryMonitor::connectionId));
            for (var connection : active) {
                var row = remaining.get(connection.connectionId());
                if (row == null || row.state() == SourceState.DISCONNECTED) continue;
                remaining.remove(connection.connectionId());
                sources.add(repositories(
                        workspaceId, connection, row, byConnection.getOrDefault(connection.connectionId(), List.of())));
            }
        }
        teams.findActive(workspaceId).ifPresent(team -> {
            var row = remaining.remove(team.connection().connectionId());
            if (row != null) sources.add(channels(team, row));
        });
        collections
                .active(workspaceId, id -> {
                    var row = remaining.get(id);
                    return row != null && row.state() == SourceState.ACTIVE && readableToken(workspaceId, id);
                })
                .forEach(state -> {
                    var row = remaining.remove(state.connectionId());
                    if (row != null) sources.add(collections(state, row));
                });
        for (var row : remaining.values()) {
            boolean connected = row.state() != SourceState.DISCONNECTED;
            sources.add(new WorkSourceDTO(connected, false, false, null, connected, false, row.reference()));
        }
        submissions
                .permitted(workspaceId)
                .forEach(kind -> sources.add(new WorkSourceDTO(
                        true,
                        true,
                        true,
                        null,
                        false,
                        true,
                        ProviderReference.Origin.submission(kind).tool(null, false))));
        return new WorkspaceSetupDTO(sources.stream().noneMatch(WorkSourceDTO::ready), List.copyOf(sources));
    }

    private boolean readableToken(long workspaceId, long connectionId) {
        try {
            return connectionStatus.hasToken(workspaceId, connectionId);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            // The connection records the problem. Other sources can still be ready.
            return false;
        }
    }

    private WorkSourceDTO repositories(
            long id, ActiveConnection connection, RecordedSource source, List<RepositoryMonitor> repositories) {
        var admitted =
                reviewed.inScope(id, repositories.stream().map(row -> row.id()).collect(Collectors.toSet()));
        var selected =
                repositories.stream().filter(row -> admitted.contains(row.id())).toList();
        boolean usable = source.state() == SourceState.ACTIVE
                && scm.findForRequests(id, connection.connectionId())
                        .filter(current -> current.fencingToken().equals(connection.fencingToken()))
                        .isPresent()
                && (connection.authMode() == AuthMode.INSTALLATION_APP || readableToken(id, connection.connectionId()));
        boolean failed = selected.stream().anyMatch(row -> row.unavailableSince() != null || row.readFailed());
        var read = selected.stream()
                .filter(row -> row.issuesReadAt() != null && row.changesReadAt() != null)
                .toList();
        return new WorkSourceDTO(
                true,
                usable,
                !selected.isEmpty(),
                !read.isEmpty(),
                failed || !usable,
                usable && read.stream().anyMatch(row -> row.unavailableSince() == null),
                source.reference());
    }

    private static WorkSourceDTO collections(CollectionReadiness.State state, RecordedSource source) {
        return new WorkSourceDTO(
                true,
                state.usable(),
                state.selected(),
                state.firstRead(),
                state.failed() || !state.usable(),
                state.usable() && state.firstRead(),
                source.reference());
    }

    private WorkSourceDTO channels(MessageTeam team, RecordedSource source) {
        var provider = states.stream()
                .filter(state -> state.kind().equals(team.connection().kind()))
                .findFirst();
        var rows = provider.stream()
                .flatMap(state -> state.resources(team.ref(), team.connection().connectionId()).stream())
                .toList();
        var active = rows.stream()
                .filter(row -> row.state() == SyncResourceState.State.ACTIVE)
                .toList();
        boolean usable = source.state() == SourceState.ACTIVE
                && provider.isPresent()
                && readableToken(team.workspaceId(), team.connection().connectionId())
                && teams.findUse(team.workspaceId())
                        .allowed()
                        .filter(team::equals)
                        .isPresent()
                && messages.find(team.workspaceId())
                        .filter(grant ->
                                grant.connectionId() == team.connection().connectionId())
                        .isPresent();
        return new WorkSourceDTO(
                true,
                usable,
                !active.isEmpty(),
                active.stream().anyMatch(row -> row.lastSyncedAt() != null),
                !usable
                        || rows.stream()
                                .anyMatch(row ->
                                        row.lastError() != null || row.state() == SyncResourceState.State.FAILED),
                usable && !active.isEmpty(),
                source.reference());
    }
}
