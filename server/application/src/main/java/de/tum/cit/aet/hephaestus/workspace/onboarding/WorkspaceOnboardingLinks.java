package de.tum.cit.aet.hephaestus.workspace.onboarding;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceOnboardingLinks {
    private final ConnectionQueries connections;
    private final LoginProviderQuery providers;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry registry;

    List<WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO> options(
            long workspaceId, long accountId, List<Long> required) {
        var links = identities.activeLinksForAccount(accountId);
        var enabledProviders = providers.enabledProviders();
        var result = new ArrayList<WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO>();
        for (var connection : connections.findByWorkspaceId(workspaceId)) {
            if (connection.kind() != IntegrationKind.SLACK && connection.kind() != IntegrationKind.OUTLINE) continue;
            String type = connection.kind().name();
            String server = serverUrl(connection);
            String team = teamId(connection);
            var provider = enabledProviders.stream()
                    .filter(p -> p.type().equals(type)
                            && origin(server) != null
                            && Objects.equals(origin(p.serverUrl()), origin(server)))
                    .findFirst()
                    .orElse(null);
            boolean available = connection.state() == IntegrationState.ACTIVE
                    && provider != null
                    && team != null
                    && !team.isBlank();
            boolean linked = team != null
                    && !team.isBlank()
                    && origin(server) != null
                    && links.stream()
                            .anyMatch(link -> type.equals(registry.providerTypeName(link.providerId()))
                                    && Objects.equals(
                                            origin(registry.providerServerUrl(link.providerId())), origin(server))
                                    && team.equals(link.teamKey()));
            long id = connection.id();
            String name = connection.displayName();
            result.add(new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                    id,
                    name == null || name.isBlank() ? type.equals("SLACK") ? "Slack" : "Outline" : name,
                    type,
                    provider == null ? null : provider.registrationId(),
                    teamName(connection),
                    required.contains(id),
                    available,
                    linked));
        }
        // A removed required integration stays visible as a configuration problem, never a silent
        // waiver.
        for (long id : required)
            if (result.stream().noneMatch(link -> link.connectionId() == id)) {
                result.add(new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                        id, "Unavailable integration", "UNKNOWN", null, null, true, false, false));
            }
        return List.copyOf(result);
    }

    private static @Nullable String serverUrl(ConnectionView connection) {
        var config = connection.config();
        if (config instanceof ConnectionConfig.SlackConfig) return "https://slack.com";
        return config instanceof ConnectionConfig.OutlineConfig outline ? outline.serverUrl() : null;
    }

    private static @Nullable String teamId(ConnectionView connection) {
        return connection.config() instanceof ConnectionConfig.SlackConfig slack
                ? slack.teamId()
                : connection.instanceKey();
    }

    private static @Nullable String teamName(ConnectionView connection) {
        return connection.config() instanceof ConnectionConfig.SlackConfig slack ? slack.teamName() : null;
    }

    private static @Nullable String origin(@Nullable String value) {
        return ScmOrigin.of(value).orElse(null);
    }
}
