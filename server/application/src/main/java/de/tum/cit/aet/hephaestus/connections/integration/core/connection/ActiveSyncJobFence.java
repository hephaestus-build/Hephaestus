package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import java.util.Optional;

/**
 * Stops a connection's sync job before a disconnect that must not run beside it. Work owns the sync jobs and
 * implements this; the disconnect asks under the connection's lifecycle lock, before it writes anything.
 */
public interface ActiveSyncJobFence {
    /**
     * Requests cooperative cancellation of the job that holds the connection.
     *
     * @return the id of the job still holding the connection, empty when the connection is free
     */
    Optional<Long> requestCancelForTeardown(long connectionId);
}
