package de.tum.cit.aet.hephaestus.work.spi;

import org.jspecify.annotations.Nullable;

public record ItemRef(
        long workspaceId,
        long itemId,
        ItemKind kind,
        Long sourceId,
        @Nullable Long parentId,
        @Nullable Long connectionId,
        @Nullable String sourceTool) {
    /** Submissions and unbound history have no importing connection. */
    public ItemRef(long workspaceId, long itemId, ItemKind kind, Long sourceId, @Nullable Long parentId) {
        this(workspaceId, itemId, kind, sourceId, parentId, null, null);
    }

    /** An item keeps its tool for good, also before its first connection. A connection always belongs to a tool. */
    public ItemRef {
        if (workspaceId <= 0
                || itemId <= 0
                || (connectionId != null && connectionId <= 0)
                || (connectionId != null && sourceTool == null)
                || (sourceTool != null && sourceTool.isBlank())
                || sourceId <= 0
                || (parentId != null && (parentId <= 0 || parentId == itemId)))
            throw new IllegalArgumentException("Invalid item reference");
    }
}
