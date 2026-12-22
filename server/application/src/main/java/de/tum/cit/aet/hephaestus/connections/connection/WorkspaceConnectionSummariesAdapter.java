package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class WorkspaceConnectionSummariesAdapter implements WorkspaceConnectionSummaries {
    // Slack uses team subdomains.
    private static final String SLACK_HOSTS = ".slack.com";
    private final ConnectionRepository connectionRepository;

    WorkspaceConnectionSummariesAdapter(ConnectionRepository connectionRepository) {
        this.connectionRepository = connectionRepository;
    }

    @Override
    public Map<Long, Listing> listings(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectionRepository.WorkspaceConfigRow> active =
                connectionRepository.findActiveWorkspaceConfigs(workspaceIds);
        var sourceKinds = new HashMap<Long, IntegrationKind>();
        for (var row : active) {
            if (SourceConnectionReader.SOURCE_KINDS.contains(row.kind())
                    && sourceKinds.put(row.workspaceId(), row.kind()) != null) {
                throw new IllegalStateException(SourceConnectionReader.TWO_ACTIVE);
            }
        }
        var linkHosts = providerHosts(workspaceIds, active);
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) {
            listings.put(id, new Listing(sourceKinds.get(id), linkHosts.getOrDefault(id, Set.of())));
        }
        return listings;
    }

    /** The allowed hosts of each workspace, from its active connections that the caller already read. */
    private static Map<Long, Set<String>> providerHosts(
            Collection<Long> workspaceIds, List<ConnectionRepository.WorkspaceConfigRow> active) {
        var hosts = new HashMap<Long, Set<String>>();
        for (Long id : workspaceIds) hosts.put(id, new HashSet<>());
        for (var row : active) {
            var allowed = hosts.get(row.workspaceId());
            if (allowed == null) continue;
            switch (row.config()) {
                case ConnectionConfig.GitHubAppConfig app -> addHost(allowed, app.serverUrl());
                case ConnectionConfig.GitHubPatConfig pat -> addHost(allowed, pat.serverUrl());
                case ConnectionConfig.GitLabConfig gitlab -> addHost(allowed, gitlab.serverUrl());
                case ConnectionConfig.OutlineConfig outline -> addHost(allowed, outline.serverUrl());
                case ConnectionConfig.SlackConfig slack -> {
                    allowed.add(SLACK_HOSTS.substring(1));
                    allowed.add(SLACK_HOSTS);
                }
                default -> {}
            }
        }
        hosts.replaceAll((id, allowed) -> Set.copyOf(allowed));
        return hosts;
    }

    private static void addHost(Set<String> allowed, @Nullable String url) {
        var host = host(url);
        if (host != null) allowed.add(host);
    }

    private static @Nullable String host(@Nullable String url) {
        if (url == null || url.isBlank()) return null;
        try {
            var host = URI.create(url.trim()).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
