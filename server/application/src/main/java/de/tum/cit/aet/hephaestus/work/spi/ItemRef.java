package de.tum.cit.aet.hephaestus.work.spi;

import org.jspecify.annotations.Nullable;

public record ItemRef(
        long workspaceId,
        long itemId,
        ItemKind kind,
        Long sourceId,
        @Nullable Long parentId) {
    public ItemRef {

        if (workspaceId <= 0
                || itemId <= 0
                || sourceId <= 0
                || (parentId != null && (parentId <= 0 || parentId == itemId)))
            throw new IllegalArgumentException("Invalid item reference");
    }
}
