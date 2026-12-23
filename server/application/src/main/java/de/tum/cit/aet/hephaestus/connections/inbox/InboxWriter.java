package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventIntake.Arrival;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Stores one verified arrival under the receiver's active connection lock. All work joins the receive transaction. */
@NamedInterface(name = "spi", propagate = false)
public interface InboxWriter {
    IntegrationKind kind();

    int store(LockedBinding binding, Arrival arrival);

    @NamedInterface(name = "spi", propagate = false)
    record LockedBinding(long id, @Nullable String providerAccountId, ConnectionConfig config) {}
}
