package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The boards that members sent for a review (ADR 0165). A board holds no person: its versions do. The module that stores
 * submitted work implements this port. It checks no membership and no key, so the caller applies the access rule of
 * {@link BoardCaptures} first.
 */
public interface Boards {
    /**
     * Whether the workspace has the board, with its row share-locked until the caller's transaction ends. Requires a
     * transaction.
     */
    boolean hold(long workspaceId, long boardId);

    /** As {@link #hold}, but it does not wait: false also while another transaction holds the row. */
    boolean tryHold(long workspaceId, long boardId);

    /**
     * What a version calls each of {@code elementIds}, for a page that names what a result cites. An element that the
     * version does not hold is absent, and so is each element of a version that is not available.
     */
    Map<String, String> labels(long workspaceId, UUID versionId, Collection<String> elementIds);

    /** The codes of what a version left out of the board, such as images. Empty for a version that is not available. */
    List<String> leftOut(long workspaceId, UUID versionId);
}
