package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore.Arrival;
import org.jspecify.annotations.Nullable;

/** Stores one verified arrival under the receiver's active connection lock. All work joins the receive transaction. */
public interface VerifiedWebhookHandoff {
    IntegrationKind kind();

    int store(LockedBinding binding, Arrival arrival);

    record LockedBinding(long id, @Nullable String instanceKey, ConnectionConfig config) {}
}
