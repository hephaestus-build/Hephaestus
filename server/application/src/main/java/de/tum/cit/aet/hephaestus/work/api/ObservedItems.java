package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Optional;

/** An item can remain after a connection stops supplying it. */
public interface ObservedItems {
    record Selected(String provider, Optional<Long> connection) {}

    Optional<Selected> selected(long workspaceId, long itemId);

    Optional<Long> acting(long workspaceId, long itemId);

    boolean holdForAction(Principal owner, long itemId);

    Optional<ItemDescriptor> actionTarget(Principal owner, long itemId);

    Optional<ItemKind> hold(Principal owner, long itemId);
}
