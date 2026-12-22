package de.tum.cit.aet.hephaestus.connections.provider.outline;

/** The change notifications that Outline sends for a workspace. */
public interface OutlineWebhookSubscriptions {
    /**
     * Checks the subscription of the workspace at Outline, and registers a new one if it is missing or unusable.
     * Changes nothing if the workspace has no usable connection. Call it outside a transaction.
     */
    void ensureSubscription(long workspaceId);
}
