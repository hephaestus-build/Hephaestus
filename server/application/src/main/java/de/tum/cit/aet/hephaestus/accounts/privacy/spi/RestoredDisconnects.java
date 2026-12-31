package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;

/** Ends again, after a database restore, a connection that the erasure recovery manifest lists. */
public interface RestoredDisconnects {

    /**
     * Ends the connection and deletes its credential, and lets its local data wait for {@code eraseAfter}, which can be in
     * the past: the next pass then erases it.
     *
     * @param removalOwed whether to record the removal of what the connection installed at the provider
     * @return whether it changed the connection: false when the restore has no such connection in the workspace, or its
     *     data is erased already or waits for this date
     */
    boolean endAgain(long workspaceId, long connectionId, Instant eraseAfter, boolean removalOwed);

    /**
     * Gives an admin time to connect again a connection that the restore brought back as ended, although an admin had
     * connected it again before the restore. Without this, its restored date erases the data that the admin kept.
     *
     * @return whether it moved the date: false when the restore has no such connection in the workspace, or its data does
     *     not wait for an erasure
     */
    boolean keepAgain(long workspaceId, long connectionId);

    /**
     * Erases the connection's local data, releases its credential and disconnects it. The removal at a provider that it
     * records is tried after commit and retried until provider egress is open again; the erasure never waits for it.
     *
     * @param erasedAt when the data was erased. A store outside the database, such as the sessions, can come from an older
     *     backup, so it hears of this erasure again also when the data in the database is erased already
     * @return whether it erased: false when the restore has no such connection in the workspace or it is disconnected
     *     already and its data is erased
     * @throws IllegalStateException if an owner of its stored data is missing
     */
    boolean disconnectAgain(long workspaceId, long connectionId, Instant erasedAt);
}
