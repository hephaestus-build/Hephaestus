package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Objects;
import org.springframework.modulith.NamedInterface;

/**
 * Per-connection lifecycle. A connection exists once its provider confirmed it, so an unfinished attempt has no state
 * here. Reconnect reuses the row; {@link ConnectionLife} asks for a check at the provider first.
 */
@ContinuingLifecycle(
        "A reconnect reuses the connection identity and advances its lifecycle generation; disconnect is not terminal.")
@NamedInterface(name = "connection", propagate = false)
public enum ConnectionState implements Lifecycle<ConnectionState> {
    /** Credentials valid; the integration is usable. */
    ACTIVE,
    /** Disconnected; a verified reconnect can start a new generation of this connection. */
    DISCONNECTED;

    @Override
    public boolean canTransitionTo(ConnectionState next) {
        return this != Objects.requireNonNull(next);
    }
}
