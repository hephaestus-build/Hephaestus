package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class MembershipSearchScope {
    private final WorkspaceRepository workspaces;
    private final WorkspaceRoots.Organizations links;
    private final ConnectedProvider provider;
    private final IdentityProviderLookup providers;

    MembershipSearch.Filter filter(
            long workspaceId, @Nullable String query, @Nullable Long teamId, boolean activeOnly) {
        var roster = teamId == null
                ? null
                : workspaces.findRosterConnection(workspaceId).orElse(null);
        Long providerId = teamId == null
                ? provider.findIdentityProviderId(workspaceId).orElse(null)
                : provider.activeSources(workspaceId).stream()
                        .filter(source -> roster != null && source.connectionId() == roster)
                        .findFirst()
                        .flatMap(source -> providers.findId(source.kind().scmProviderType(), source.serverUrl()))
                        .orElse(null);
        return new MembershipSearch.Filter(
                workspaceId,
                providerId,
                links.organizationOf(workspaceId, roster).orElse(null),
                query == null || query.isBlank() ? null : query.strip(),
                teamId,
                activeOnly);
    }
}
