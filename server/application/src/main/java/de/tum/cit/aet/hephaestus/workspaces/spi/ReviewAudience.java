package de.tum.cit.aet.hephaestus.workspaces.spi;

/** Who reads a review (ADR 0167 decision 3). The server sets it once, when it creates the review. */
public enum ReviewAudience {
    /** The workspace admins and owners, as for a scan. */
    OPERATIONAL,
    /** The members of the workspace who open the reviewed board, which carries its key (ADR 0165). */
    BOARD,
    /** The readers of one person's work. */
    PERSONAL
}
