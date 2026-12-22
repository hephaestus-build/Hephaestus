package de.tum.cit.aet.hephaestus.connections.removal;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperation.State;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A removal's provider identity is pseudonymous security data, never an authorization credential. */
public record ProviderResourceRemovalDTO(
        @NonNull UUID id,
        @NonNull String identityHash,
        @NonNull IntegrationKind kind,
        @NonNull String origin,
        @NonNull ResourceType resourceType,
        @NonNull String parentId,
        @Nullable String resourceId,
        @NonNull State state,
        @NonNull Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean replacementInUse,

        @Schema(description = "Whether the person who asks can release the removal here") @NonNull
        ProviderResourceRemovalRelease release,

        @NonNull List<OwnerDTO> owners) {
    public record OwnerDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long connectionId,

            @NonNull String workspaceSlug) {}

    public static ProviderResourceRemovalDTO from(
            ProviderResourceOperationView operation,
            List<OwnerDTO> owners,
            boolean replacementInUse,
            ProviderResourceRemovalRelease release) {
        var resource = operation.resource();
        return new ProviderResourceRemovalDTO(
                operation.id(),
                operation.identityHash(),
                operation.kind(),
                resource.origin(),
                resource.type(),
                resource.parentId(),
                resource.type() == ResourceType.BOT_TOKEN ? null : resource.resourceId(),
                operation.state(),
                operation.createdAt(),
                replacementInUse,
                release,
                owners);
    }
}
