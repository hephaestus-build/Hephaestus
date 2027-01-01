package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationState;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A removal's provider identity is pseudonymous security data, never an authorization credential. */
public record ProviderResourceCleanupDTO(
        @NonNull UUID id,
        @NonNull String identityHash,
        @NonNull IntegrationKind kind,
        @NonNull String origin,
        @NonNull ResourceType resourceType,
        @NonNull String parentId,
        @Nullable String resourceId,
        @NonNull ProviderResourceOperationState state,
        @NonNull Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean replacementInUse,

        @Schema(description = "Whether the person who asks can release the removal here") @NonNull
        ProviderResourceCleanupRelease release,

        @NonNull List<OwnerDTO> owners) {
    public record OwnerDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long connectionId,

            @NonNull String workspaceSlug) {}

    /** {@code release} applies after the provider answered a registration that still runs. */
    public static ProviderResourceCleanupDTO from(
            ProviderResourceOperationView operation,
            List<OwnerDTO> owners,
            boolean replacementInUse,
            ProviderResourceCleanupRelease release) {
        var resource = operation.resource();
        return new ProviderResourceCleanupDTO(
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
                operation.state() == ProviderResourceOperationState.REGISTERING
                        ? ProviderResourceCleanupRelease.REGISTERING
                        : release,
                owners);
    }
}
