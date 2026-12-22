package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.event.EventIntake.Arrival;
import org.jspecify.annotations.Nullable;

/** Stores one verified arrival under the receiver's active connection lock. All work joins the receive transaction. */
public interface InboxWriter {
    IntegrationKind kind();

    int store(LockedBinding binding, Arrival arrival);

    record LockedBinding(long id, @Nullable String providerAccountId, ConnectionConfig config) {}
}
