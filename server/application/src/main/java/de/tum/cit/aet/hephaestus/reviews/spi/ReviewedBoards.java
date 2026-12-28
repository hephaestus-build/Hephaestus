package de.tum.cit.aet.hephaestus.reviews.spi;

/** The hold on the board of a review (ADR 0165), for the module that writes the board's feedback. */
public interface ReviewedBoards {
    /**
     * Whether the workspace has the board, with its row share-locked until the caller's transaction ends. Requires a
     * transaction.
     */
    boolean hold(long workspaceId, long boardId);

    /** As {@link #hold}, but it does not wait: false also while another transaction holds the row. */
    boolean tryHold(long workspaceId, long boardId);
}
