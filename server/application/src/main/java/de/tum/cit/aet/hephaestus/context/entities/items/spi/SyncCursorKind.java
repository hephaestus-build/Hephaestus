package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/** What a cursor, a recent window or a backfill state of a monitored repository belongs to. */
public enum SyncCursorKind {
    ISSUE,
    /** Pull request / merge request. */
    PULL_REQUEST,
}
