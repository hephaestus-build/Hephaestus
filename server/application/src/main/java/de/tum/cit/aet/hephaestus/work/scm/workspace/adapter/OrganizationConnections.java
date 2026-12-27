package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Matches the source of a roster to the provider and group that a workspace reads now. */
@Component
@RequiredArgsConstructor
class OrganizationConnections {
    private final WorkspaceActorSelector actorSelector;
    private final ActiveConnections sources;
    private final GitProviderRegistry providers;

    IdentityProviderType providerType(long providerId) {
        return IdentityProviderType.valueOf(providers.providerTypeName(providerId));
    }

    boolean matchesProvider(long workspaceId, long providerId) {
        return actorSelector
                .connectedProviderId(workspaceId)
                .filter(connected -> connected == providerId)
                .isPresent();
    }

    boolean matchesGroup(long workspaceId, long providerId, @Nullable Long groupId, @Nullable Long linkedGroupId) {
        // The caller writes the grants of the group it names, not of the group the workspace is linked to now: a link
        // that changed while this waited must agree with a named source, never stand in for it.
        boolean sameSource = groupId == null || linkedGroupId == null || groupId.equals(linkedGroupId);
        Long knownGroupId = groupId != null ? groupId : linkedGroupId;
        Long connectedGroupId =
                sources.findActive(workspaceId).flatMap(GroupFacts::groupOf).orElse(null);
        boolean sameGroup = sameSource
                && (connectedGroupId == null || knownGroupId == null || connectedGroupId.equals(knownGroupId));
        return sameGroup && matchesProvider(workspaceId, providerId);
    }
}
