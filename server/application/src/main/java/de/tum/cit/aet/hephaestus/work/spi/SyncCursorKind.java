package de.tum.cit.aet.hephaestus.work.spi;

/** What a cursor, a recent window or a backfill state of a monitored repository belongs to. */
public enum SyncCursorKind {
    ISSUE,
    /** Pull request / merge request. */
    PULL_REQUEST,
}
