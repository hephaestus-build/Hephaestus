package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import java.io.Serial;

/**
 * A connection cannot start while the workspace still stores the data of one that ended: the owners erase by workspace,
 * so the erasure would take the new connection's data too. The message is written for the person who connects. The data
 * goes later, so an event of the provider that meets it is tried again.
 */
public final class ConnectionDataKeptException extends ConnectionModeConflictException implements TransientFailure {

    @Serial
    private static final long serialVersionUID = 1L;

    private ConnectionDataKeptException(String message) {
        super(message);
    }

    /** The erasure is due, and it runs now or is tried again soon. */
    static ConnectionDataKeptException erasing() {
        return new ConnectionDataKeptException(
                "Hephaestus is still erasing the data of the connection that ended. " + "Try again in a few minutes.");
    }

    /** The data of another connection waits for its date. */
    static ConnectionDataKeptException otherInstance() {
        return new ConnectionDataKeptException(
                "This workspace still stores data from another connection whose app was removed at the provider. "
                        + "Connect that one again, or select \"Erase now\" on its page first.");
    }
}
