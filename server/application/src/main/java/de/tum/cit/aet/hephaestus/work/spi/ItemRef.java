package de.tum.cit.aet.hephaestus.work.spi;

import org.jspecify.annotations.Nullable;

public record ItemRef(
        long workspaceId,
        long itemId,
        ItemKind kind,
        @Nullable Long sourceId,
        @Nullable Long parentId,
        @Nullable String path,
        @Nullable Long connectionId,
        @Nullable String sourceTool) {
    /** Submissions and unbound history have no importing connection. */
    public ItemRef(
            long workspaceId,
            long itemId,
            ItemKind kind,
            @Nullable Long sourceId,
            @Nullable Long parentId,
            @Nullable String path) {
        this(workspaceId, itemId, kind, sourceId, parentId, path, null, null);
    }

    public ItemRef {

        if (workspaceId <= 0
                || itemId <= 0
                || (connectionId != null && connectionId <= 0)
                || (connectionId == null) != (sourceTool == null)
                || (sourceTool != null && sourceTool.isBlank())
                || (sourceId != null && sourceId <= 0)
                || (parentId != null && (parentId <= 0 || parentId == itemId))
                || ((sourceId == null) == (path == null))
                || (path != null && (path.isBlank() || parentId == null)))
            throw new IllegalArgumentException("Invalid item reference");
    }
}
