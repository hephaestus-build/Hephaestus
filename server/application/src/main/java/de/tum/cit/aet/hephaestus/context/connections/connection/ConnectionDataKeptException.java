package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import java.io.Serial;

/**
 * A reconnect must wait for its erasure. A tool with workspace-wide data must also wait for an earlier account.
 * Provider events retry once the erasure can finish.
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
