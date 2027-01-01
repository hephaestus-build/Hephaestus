package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.ProviderTime;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A selected provider change, published inside the transaction that verified the connection and the item.
 * A local sync can observe the row before its native revision is available.
 *
 * @param occurredAt when the act happened, as the provider dates exactly this act, or null */
public record ProviderOccasion(
        ItemRef item,
        ItemEventName name,
        @Nullable ProviderVersion nativeRevision,
        @Nullable Instant occurredAt,
        FoundBy foundBy,
        @Nullable Long actorUserId,
        @Nullable String sourceKey,
        @Nullable ProviderTime providerTime) {
    public long workspaceId() {
        return item.workspaceId();
    }

    public ProviderOccasion {
        if (item.connectionId() == null || !item.kind().equals(name.kind()))
            throw new IllegalArgumentException("The occasion needs the selected provider item");
    }
}
