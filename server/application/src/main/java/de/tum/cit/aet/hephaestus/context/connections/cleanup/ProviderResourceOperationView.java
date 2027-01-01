package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Read projection; writes keep the removal entity and its version. */
public record ProviderResourceOperationView(
        UUID id,
        String identityHash,
        IntegrationKind kind,
        String origin,
        ResourceType resourceType,
        String parentId,
        String resourceId,
        @Nullable String ownershipHash,
        ProviderResourceOperationState state,
        Instant createdAt) {
    /** A connection that requested the removal. */
    public record Owner(UUID operationId, long connectionId, long workspaceId) {}

    /** A removal and every connection that requested it. The list is empty when their workspaces are gone. */
    public record WithOwners(ProviderResourceOperationView removal, List<Owner> owners) {}

    public ProviderResource resource() {
        return new ProviderResource(kind, origin, resourceType, parentId, resourceId, ownershipHash);
    }
}
