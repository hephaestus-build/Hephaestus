package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ConnectedProviderAdapter implements ConnectedProvider {
    private final ActiveConnections sources;
    private final RepositorySources repositorySources;
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final IntegrationCatalog tools;
    private final SystemSecrets secrets;

    @Override
    public List<Provider> activeSources(long workspaceId) {
        return sources.activeSources(workspaceId).stream()
                .map(source ->
                        new Provider(source.connectionId(), source.kind(), source.serverUrl(), source.setsRoles()))
                .toList();
    }

    @Override
    public Map<Long, Listing> findAll(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        var active = organization
                .collect(
                        workspaceIds,
                        workspace -> connections.findActiveWorkspaceConfigs(workspace, tools.readableKinds()))
                .stream()
                .collect(Collectors.groupingBy(WorkspaceConfigRow::workspaceId));
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) listings.put(id, listing(active.getOrDefault(id, List.of())));
        return listings;
    }

    private Listing listing(List<WorkspaceConfigRow> active) {
        var hosts = new HashSet<String>();
        var kinds = new HashSet<IntegrationKind>();
        var sites = new ArrayList<ProviderReference>();
        var teamSources = new ArrayList<TeamSource>();
        var activitySources = new ArrayList<ProviderReference>();
        for (var row : active) {
            if (!row.config().kind().equals(row.kind())) continue;
            hosts.addAll(row.config().linkHosts());
            if (row.kind().family() != IntegrationFamily.SCM) {
                row.config().accountLink().ifPresent(link -> {
                    var team = link.teamId();
                    if (team != null && !team.isBlank())
                        ScmOrigin.serverUrl(link.serverUrl())
                                .ifPresent(origin -> teamSources.add(
                                        new TeamSource(row.connectionId(), row.kind(), origin, team, link.teamName())));
                });
                continue;
            }
            row.config().sourceAccess().ifPresent(access -> {
                kinds.add(row.kind());
                ScmOrigin.serverUrl(access.serverUrl()).ifPresent(origin -> {
                    var source = ProviderReference.Origin.connection(row.connectionId(), row.kind(), origin);
                    activitySources.add(source.activityTool(row.accountPath(), secrets));
                    if (origin.startsWith("https://")) sites.add(source.tool(row.accountPath(), false));
                });
            });
        }
        return new Listing(
                Set.copyOf(hosts),
                Set.copyOf(kinds),
                List.copyOf(sites),
                List.copyOf(activitySources),
                List.copyOf(teamSources));
    }

    @Override
    public Optional<Long> findIdentityServerId(long workspaceId) {
        return repositorySources.serverId(workspaceId);
    }

    @Override
    public Optional<Instant> findConnectedAt(long workspaceId, long connectionId) {
        return sources.findActive(workspaceId, connectionId)
                .flatMap(source -> connections.findCreatedAt(source.connectionId(), workspaceId));
    }

    @Override
    public List<RecordedSource> sourceStates(long workspaceId) {
        return connections.findSummaryRows(workspaceId, tools.readableKinds()).stream()
                .map(row -> {
                    boolean stopped = row.problems().stream()
                            .anyMatch(problem -> problem.type().stopsSync());
                    var status = row.state() == ConnectionState.DISCONNECTED
                            ? SourceState.DISCONNECTED
                            : stopped ? SourceState.STOPPED : SourceState.ACTIVE;
                    return new RecordedSource(
                            row.id(),
                            row.kind(),
                            status,
                            ConnectionSummaryDTO.reference(row.id(), row.config(), row.displayName(), row.state()));
                })
                .toList();
    }

    @Override
    public List<LinkableConnection> findLinkable(long workspaceId) {
        return connections.findSettingsRows(workspaceId, tools.readableKinds()).stream()
                .flatMap(connection -> connection.config().accountLink().stream()
                        .map(link -> new LinkableConnection(
                                connection.id(),
                                connection.kind(),
                                connection.state() == ConnectionState.ACTIVE,
                                link.serverUrl(),
                                link.teamId(),
                                link.teamName(),
                                connection.displayName())))
                .toList();
    }
}
