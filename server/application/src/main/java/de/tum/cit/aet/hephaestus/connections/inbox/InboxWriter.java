package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventIntake.Arrival;
import org.springframework.modulith.NamedInterface;

/**
 * Stores one verified arrival of an active connection, which the receiver holds locked. All work joins the receive
 * transaction.
 */
@NamedInterface(name = "spi", propagate = false)
public interface InboxWriter {
    IntegrationKind kind();

    int store(long connectionId, Arrival arrival);
}
