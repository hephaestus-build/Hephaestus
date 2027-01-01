package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import org.jspecify.annotations.Nullable;

public record ItemRegistration(
        long workspaceId,
        ItemKind kind,
        Long sourceId,
        @Nullable Long parentId) {
    public ItemRegistration {

        if (workspaceId <= 0 || sourceId <= 0 || (parentId != null && parentId <= 0))
            throw new IllegalArgumentException("Invalid item registration");
    }
}
