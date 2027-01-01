package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import org.jspecify.annotations.Nullable;

/** Proves the stored sender of a delivery before a handler sees it. */
public interface ProviderEventProof {
    boolean owns(String subject);

    /** A null answer acknowledges a delivery whose route no longer holds. */
    Event.@Nullable Connection prove(@Nullable Long workspaceId, ProviderEvent event);
}
