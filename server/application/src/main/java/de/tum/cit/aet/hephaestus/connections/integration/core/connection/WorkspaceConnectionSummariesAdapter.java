package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class WorkspaceConnectionSummariesAdapter implements WorkspaceConnectionSummaries {
    private final ConnectionRepository connectionRepository;
    private final ModelLinkHosts modelLinkHosts;

    WorkspaceConnectionSummariesAdapter(ConnectionRepository connectionRepository, ModelLinkHosts modelLinkHosts) {
        this.connectionRepository = connectionRepository;
        this.modelLinkHosts = modelLinkHosts;
    }

    @Override
    public Summary of(long workspaceId) {
        var active = connectionRepository.findWorkspaceMetadata(workspaceId);
        var source = active.stream()
                .filter(row -> row.kind() != IntegrationKind.SLACK)
                .findFirst();
        var slack = active.stream()
                .filter(row -> row.kind() == IntegrationKind.SLACK)
                .findFirst();
        var kind = source.map(ConnectionRepository.WorkspaceMetadataRow::kind).orElse(null);
        var config =
                source.map(ConnectionRepository.WorkspaceMetadataRow::config).orElse(null);
        var credentialPresent = source.map(ConnectionRepository.WorkspaceMetadataRow::credentialsPresent)
                .orElse(false);
        String serverUrl = null;
        Long installationId = null;
        Instant linkedAt = null;
        boolean hasPat = false;
        boolean webhookRegistered = false;
        if (kind == IntegrationKind.GITHUB && config instanceof ConnectionConfig.GitHubAppConfig app) {
            serverUrl = app.serverUrl();
            installationId = app.installationId();
            linkedAt = source.map(ConnectionRepository.WorkspaceMetadataRow::createdAt)
                    .orElseThrow();
        } else if (kind == IntegrationKind.GITHUB && config instanceof ConnectionConfig.GitHubPatConfig pat) {
            serverUrl = pat.serverUrl();
            hasPat = credentialPresent;
        } else if (kind == IntegrationKind.GITLAB && config instanceof ConnectionConfig.GitLabConfig group) {
            serverUrl = group.serverUrl();
            hasPat = credentialPresent;
            webhookRegistered =
                    group.gitlabWebhookId() != null || !group.projectHooks().isEmpty();
        }
        return new Summary(
                kind,
                serverUrl,
                installationId,
                linkedAt,
                hasPat,
                slack.map(ConnectionRepository.WorkspaceMetadataRow::credentialsPresent)
                        .orElse(false),
                slack.map(ConnectionRepository.WorkspaceMetadataRow::id).orElse(null),
                webhookRegistered);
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
            if (row.kind() == IntegrationKind.GITHUB || row.kind() == IntegrationKind.GITLAB) {
                sourceKinds.putIfAbsent(row.workspaceId(), row.kind());
            }
        }
        var linkHosts = modelLinkHosts.forConnections(workspaceIds, active);
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) {
            listings.put(id, new Listing(sourceKinds.get(id), linkHosts.getOrDefault(id, Set.of())));
        }
        return listings;
    }
}
