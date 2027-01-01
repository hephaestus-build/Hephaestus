package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.LoginProviderQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceOnboardingLinks {
    private final ConnectedProvider connected;
    private final LoginProviderQuery providers;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup registry;

    List<WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO> options(
            long workspaceId, long accountId, List<Long> required) {
        var links = identities.activeLinksForAccount(accountId);
        var instances = registry.requireByIds(
                links.stream().map(AccountIdentityQuery.IdentityView::serverId).collect(Collectors.toSet()));
        var enabledProviders = providers.enabledProviders();
        var result = new ArrayList<WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO>();
        for (var connection : connected.findLinkable(workspaceId)) {
            String type = connection.kind().name();
            String server = connection.serverUrl();
            String team = connection.teamId();
            var provider = enabledProviders.stream()
                    .filter(p -> p.type().equals(type)
                            && origin(server) != null
                            && Objects.equals(origin(p.serverUrl()), origin(server)))
                    .findFirst()
                    .orElse(null);
            boolean available = connection.active() && provider != null && team != null && !team.isBlank();
            boolean linked = team != null
                    && !team.isBlank()
                    && origin(server) != null
                    && links.stream().anyMatch(link -> {
                        var instance = Objects.requireNonNull(instances.get(link.serverId()));
                        return type.equals(instance.type().name())
                                && Objects.equals(origin(instance.address().orElse(null)), origin(server))
                                && team.equals(link.providerTeamId());
                    });
            long id = connection.id();
            String name = connection.displayName();
            result.add(new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                    id,
                    name == null || name.isBlank() ? connection.kind().displayName() : name,
                    provider == null ? null : provider.registrationId(),
                    connection.teamName(),
                    required.contains(id),
                    available,
                    linked,
                    ProviderReference.Origin.connection(id, connection.kind(), server)
                            .tool(name, !connection.active())));
        }
        // A removed required integration stays visible as a configuration problem, never a silent
        // waiver.
        for (long id : required)
            if (result.stream().noneMatch(link -> link.connectionId() == id)) {
                result.add(new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                        id, "Unavailable integration", null, null, true, false, false, ProviderReference.UNAVAILABLE));
            }
        return List.copyOf(result);
    }

    private static @Nullable String origin(@Nullable String value) {
        return ScmOrigin.of(value).orElse(null);
    }
}
