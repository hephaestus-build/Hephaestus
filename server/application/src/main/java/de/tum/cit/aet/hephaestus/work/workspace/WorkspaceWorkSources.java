package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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
import de.tum.cit.aet.hephaestus.work.contract.WorkSourceReadiness;
import de.tum.cit.aet.hephaestus.work.spi.CollectionReadiness;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceSetupDTO.WorkSourceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider.SourceState;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewScopeModes;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkspaceWorkSources implements WorkSourceReadiness {
    private final ActiveConnections scm;
    private final ConnectedProvider connections;
    private final WorkspaceRepositoryMonitors monitors;
    private final ReviewScopeModes scope;
    private final WorkspaceQueries workspaces;
    private final DocumentServers documents;
    private final Optional<DocumentRequests> requests;
    private final CollectionReadiness collections;
    private final MessageTeams teams;
    private final MessageRequests messages;
    private final List<ConnectionSyncStateProvider> states;
    private final BoardSubmissions submissions;

    @Override
    public boolean hasReadySource(long workspaceId) {
        return Boolean.FALSE.equals(setup(workspaceId).open());
    }

    /** An administrator sees the submission policy. No submission or personal choice enters this read. */
    public WorkspaceSetupDTO setup(long workspaceId) {
        var sources = new ArrayList<WorkSourceDTO>();
        var recorded = connections.sourceStates(workspaceId);
        scm.findActive(workspaceId)
                .ifPresent(connection -> sources.add(
                        repositories(workspaceId, connection, recorded.get(connection.kind()) == SourceState.ACTIVE)));
        teams.findActive(workspaceId)
                .ifPresent(team -> sources.add(
                        channels(team, recorded.get(team.connection().kind()) == SourceState.ACTIVE)));
        documents
                .findActive(workspaceId)
                .forEach(server ->
                        sources.add(collections(server, recorded.get(documents.kind()) == SourceState.ACTIVE)));
        var found = sources.stream().map(WorkSourceDTO::provider).collect(Collectors.toSet());
        recorded.forEach((kind, state) -> {
            if (found.contains(kind)) return;
            boolean active = state != SourceState.DISCONNECTED;
            sources.add(new WorkSourceDTO(kind, active, false, false, null, active, false));
        });
        submissions
                .permitted(workspaceId)
                .forEach(kind -> sources.add(new WorkSourceDTO(kind, true, true, true, null, false, true)));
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

    private WorkSourceDTO repositories(long id, ActiveConnection connection, boolean running) {
        var all = scope.modes(id).orElseThrow().allRepositories();
        var targets = all
                ? Set.<Long>of()
                : workspaces.reviewRepositoryTargets(id).stream()
                        .map(WorkspaceQueries.RepositoryTarget::repositoryMonitorId)
                        .collect(Collectors.toSet());
        var selected = monitors.monitors(id).stream()
                .filter(row -> all || targets.contains(row.getId()))
                .toList();
        boolean usable = running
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
                connection.kind(),
                true,
                usable,
                !selected.isEmpty(),
                !read.isEmpty(),
                failed || !usable,
                usable && read.stream().anyMatch(row -> row.getUnavailableSince() == null));
    }

    private WorkSourceDTO collections(DocumentServer server, boolean running) {
        var selection = collections.forConnection(server.workspaceId(), server.connectionId());
        boolean usable = running
                && readableToken(server.workspaceId(), documents.kind())
                && requests.filter(reader -> reader.findActive(server.workspaceId())
                                .filter(grant -> grant.connectionId() == server.connectionId())
                                .filter(reader::isCurrent)
                                .isPresent())
                        .isPresent();
        return new WorkSourceDTO(
                documents.kind(),
                true,
                usable,
                selection.selected(),
                selection.firstRead(),
                selection.failed() || !usable,
                usable && selection.firstRead());
    }

    private WorkSourceDTO channels(MessageTeam team, boolean running) {
        var provider = states.stream()
                .filter(state -> state.kind() == team.connection().kind())
                .findFirst();
        var rows = provider.stream()
                .flatMap(state -> state.resources(team.ref(), team.connection().connectionId()).stream())
                .toList();
        var active = rows.stream().filter(row -> "ACTIVE".equals(row.state())).toList();
        boolean usable = running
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
                team.connection().kind(),
                true,
                usable,
                !active.isEmpty(),
                active.stream().anyMatch(row -> row.lastSyncedAt() != null),
                !usable || rows.stream().anyMatch(row -> row.lastError() != null || "FAILED".equals(row.state())),
                usable && !active.isEmpty());
    }
}
