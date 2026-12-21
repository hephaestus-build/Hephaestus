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
    public Summary of(long workspaceId) {
        return connectionRepository.findActiveWorkspaceConfigs(List.of(workspaceId)).stream()
                .filter(WorkspaceConnectionSummariesAdapter::isSource)
                .findFirst()
                .map(row -> new Summary(row.kind(), serverUrl(row.config())))
                .orElseGet(() -> new Summary(null, null));
    }

    private static boolean isSource(ConnectionRepository.WorkspaceConfigRow row) {
        return row.kind() == IntegrationKind.GITHUB || row.kind() == IntegrationKind.GITLAB;
    }

    private static @Nullable String serverUrl(ConnectionConfig config) {
        return switch (config) {
            case ConnectionConfig.GitHubAppConfig app -> app.serverUrl();
            case ConnectionConfig.GitHubPatConfig pat -> pat.serverUrl();
            case ConnectionConfig.GitLabConfig group -> group.serverUrl();
            default -> null;
        };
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
            if (isSource(row)) {
                sourceKinds.putIfAbsent(row.workspaceId(), row.kind());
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
