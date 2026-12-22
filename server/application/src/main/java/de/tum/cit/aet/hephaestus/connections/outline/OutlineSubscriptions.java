package de.tum.cit.aet.hephaestus.connections.outline;

import org.springframework.modulith.NamedInterface;

/** The change notifications that Outline sends for a workspace. */
@NamedInterface(name = "api", propagate = false)
public interface OutlineSubscriptions {
    /**
     * Checks the subscription of the workspace at Outline, and registers a new one if it is missing or unusable.
     * Changes nothing if the workspace has no usable connection. Call it outside a transaction.
     */
    void ensureSubscription(long workspaceId);
}
