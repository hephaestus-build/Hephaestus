package de.tum.cit.aet.hephaestus.connections.removal;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import java.time.Instant;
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
        ProviderResourceOperation.State state,
        Instant createdAt) {
    public Resource resource() {
        return new Resource(kind, origin, resourceType, parentId, resourceId, ownershipHash);
    }
}
