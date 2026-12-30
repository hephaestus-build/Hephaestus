package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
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
    private final IntegrationCatalog tools;

    @Override
    public Optional<Provider> find(long workspaceId) {
        var active = sources.activeSources(workspaceId);
        if (active.size() != 1) return Optional.empty();
        var source = active.getFirst();
        return Optional.of(new Provider(source.kind(), source.serverUrl()));
    }

    @Override
    public Map<Long, Listing> findAll(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        var active = connections.findActiveWorkspaceConfigs(workspaceIds, tools.readableKinds()).stream()
                .collect(Collectors.groupingBy(WorkspaceConfigRow::workspaceId));
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) listings.put(id, listing(active.getOrDefault(id, List.of())));
        return listings;
    }

    private static Listing listing(List<WorkspaceConfigRow> active) {
        var hosts = new HashSet<String>();
        var kinds = new HashSet<IntegrationKind>();
        var sites = new ArrayList<ProviderReference>();
        var activitySources = new ArrayList<ProviderReference>();
        for (var row : active) {
            if (!row.config().kind().equals(row.kind())) continue;
            hosts.addAll(row.config().linkHosts());
            if (row.kind().family() != IntegrationFamily.SCM) continue;
            row.config().sourceAccess().ifPresent(access -> {
                kinds.add(row.kind());
                ScmOrigin.serverUrl(access.serverUrl()).ifPresent(origin -> {
                    var reference = ProviderReference.Origin.connection(row.connectionId(), row.kind(), origin)
                            .tool(null, false);
                    activitySources.add(reference);
                    if (origin.startsWith("https://")) sites.add(reference);
                });
            });
        }
        return new Listing(Set.copyOf(hosts), Set.copyOf(kinds), List.copyOf(sites), List.copyOf(activitySources));
    }

    @Override
    public Optional<Long> findIdentityProviderId(long workspaceId) {
        return repositorySources.providerId(workspaceId);
    }

    @Override
    public Optional<Instant> findConnectedAt(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> connections.findCreatedAt(source.connectionId(), workspaceId));
    }

    /** Two active source connections are no error here: a join by link then stays refused. */
    @Override
    public boolean syncsMembers(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .anyMatch(connection -> connection.kind().family() == IntegrationFamily.SCM
                        && connection.state() == ConnectionState.ACTIVE);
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
