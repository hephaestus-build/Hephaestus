package de.tum.cit.aet.hephaestus.mentor.spi;

/** The account or board that owns a request. */
public sealed interface ReviewScope {
    record Personal(long accountId) implements ReviewScope {}

    record Board(long workspaceId, long boardId) implements ReviewScope {}
}
