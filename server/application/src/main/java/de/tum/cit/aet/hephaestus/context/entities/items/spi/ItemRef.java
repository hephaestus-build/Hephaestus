package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A workspace identity. When a copy is specified, no other connection may answer for it. */
public record ItemRef(
        long workspaceId,
        long itemId,
        ItemKind kind,
        @Nullable Long connectionId) {
    public ItemRef {
        Objects.requireNonNull(kind);
        if (workspaceId <= 0 || itemId <= 0 || (connectionId != null && (connectionId <= 0 || kind.isCapturedWork())))
            throw new IllegalArgumentException("Invalid item reference");
    }

    public @Nullable String sourceTool() {
        return kind.sourceTool();
    }
}
