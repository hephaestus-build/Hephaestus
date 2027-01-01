package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A workspace identity alone grants no access. A pin identifies one import even across a reconnect. */
public record ItemRef(
        long workspaceId,
        long itemId,
        ItemKind kind,
        @Nullable String sourceTool,
        @Nullable Long parentId,
        @Nullable Long connectionId,
        @Nullable Long importId,
        @Nullable Long submissionId) {
    public ItemRef {
        Objects.requireNonNull(kind);
        if (workspaceId <= 0
                || itemId <= 0
                || (parentId != null && (parentId <= 0 || parentId == itemId || importId == null))
                || (connectionId == null) != (importId == null)
                || (connectionId != null && connectionId <= 0)
                || (importId != null && importId <= 0)
                || (sourceTool != null && !kind.belongsTo(sourceTool))
                || (sourceTool == null) != (submissionId != null)
                || kind.isCapturedWork() != (submissionId != null)
                || (submissionId != null && (submissionId <= 0 || importId != null)))
            throw new IllegalArgumentException("Invalid item reference");
    }

    public static ItemRef submission(long workspaceId, long itemId, ItemKind kind, long submissionId) {
        return new ItemRef(workspaceId, itemId, kind, null, null, null, null, submissionId);
    }
}
