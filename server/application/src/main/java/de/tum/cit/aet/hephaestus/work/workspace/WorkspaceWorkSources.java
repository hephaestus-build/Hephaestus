package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.work.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.work.spi.CollectionReadiness;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceSetupDTO.WorkSourceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider.RecordedSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider.SourceState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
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
    private final ConnectedProvider connections;
    private final WorkspaceRepositoryMonitors monitors;
    private final ReviewedMonitors reviewed;
    private final DocumentServers documents;
    private final Optional<DocumentRequests> requests;
    private final CollectionReadiness collections;
    private final MessageTeams teams;
    private final MessageRequests messages;
    private final List<ConnectionSyncStateProvider> states;
    private final BoardSubmissions submissions;

    /** An administrator sees the submission policy. No submission or personal choice enters this read. */
    public WorkspaceSetupDTO setup(long workspaceId) {
        var sources = new ArrayList<WorkSourceDTO>();
        var recorded = connections.sourceStates(workspaceId);
        var active = recorded.stream()
                .filter(row -> row.state() != SourceState.DISCONNECTED)
                .toList();
        var remaining = new LinkedHashMap<Long, RecordedSource>();
        recorded.forEach(row -> remaining.put(row.id(), row));
        // Until monitors carry a connection id, a second SCM cannot borrow the first one's readiness.
        if (active.stream()
                        .filter(row -> row.kind().family() == IntegrationFamily.SCM)
                        .count()
                == 1)
            scm.findActive(workspaceId).ifPresent(connection -> {
                var row = remaining.remove(connection.connectionId());
                if (row != null) sources.add(repositories(workspaceId, connection, row));
            });
        teams.findActive(workspaceId).ifPresent(team -> {
            var row = remaining.remove(team.connection().connectionId());
            if (row != null) sources.add(channels(team, row));
        });
        documents.findActive(workspaceId).forEach(server -> {
            var row = remaining.remove(server.connectionId());
            if (row != null) sources.add(collections(server, row));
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

    private boolean readableToken(long workspaceId, IntegrationKind kind) {
        try {
            return scm.hasToken(workspaceId, kind);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            // The connection records the problem. Other sources can still be ready.
            return false;
        }
    }

    private WorkSourceDTO repositories(long id, ActiveConnection connection, RecordedSource source) {
        var repositories = monitors.monitors(id);
        var admitted = reviewed.inScope(
                id, repositories.stream().map(row -> row.getId()).collect(Collectors.toSet()));
        var selected = repositories.stream()
                .filter(row -> admitted.contains(row.getId()))
                .toList();
        boolean usable = source.state() == SourceState.ACTIVE
                && scm.findForRequests(id)
                        .filter(current -> current.fencingToken().equals(connection.fencingToken()))
                        .isPresent()
                && (connection.authMode() == AuthMode.INSTALLATION_APP || readableToken(id, connection.kind()));
        boolean failed = selected.stream()
                .anyMatch(row -> row.getUnavailableSince() != null
                        || row.getHistoricalBackfillSyncError() != null
                        || (row.getRecentSyncError() != null
                                && row.getIssueRecentCursor() == null
                                && row.getPullRequestRecentCursor() == null));
        var read = selected.stream()
                .filter(row -> row.getIssuesSyncedAt() != null && row.getPullRequestsSyncedAt() != null)
                .toList();
        return new WorkSourceDTO(
                true,
                usable,
                !selected.isEmpty(),
                !read.isEmpty(),
                failed || !usable,
                usable && read.stream().anyMatch(row -> row.getUnavailableSince() == null),
                source.reference());
    }

    private WorkSourceDTO collections(DocumentServer server, RecordedSource source) {
        var selection = collections.forConnection(server.workspaceId(), server.connectionId());
        boolean usable = source.state() == SourceState.ACTIVE
                && readableToken(server.workspaceId(), documents.kind())
                && requests.filter(reader -> reader.findActive(server.workspaceId())
                                .filter(grant -> grant.connectionId() == server.connectionId())
                                .filter(reader::isCurrent)
                                .isPresent())
                        .isPresent();
        return new WorkSourceDTO(
                true,
                usable,
                selection.selected(),
                selection.firstRead(),
                selection.failed() || !usable,
                usable && selection.firstRead(),
                source.reference());
    }

    private WorkSourceDTO channels(MessageTeam team, RecordedSource source) {
        var provider = states.stream()
                .filter(state -> state.kind() == team.connection().kind())
                .findFirst();
        var rows = provider.stream()
                .flatMap(state -> state.resources(team.ref(), team.connection().connectionId()).stream())
                .toList();
        var active = rows.stream().filter(row -> "ACTIVE".equals(row.state())).toList();
        boolean usable = source.state() == SourceState.ACTIVE
                && provider.isPresent()
                && readableToken(team.workspaceId(), team.connection().kind())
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
                !usable || rows.stream().anyMatch(row -> row.lastError() != null || "FAILED".equals(row.state())),
                usable && !active.isEmpty(),
                source.reference());
    }
}
