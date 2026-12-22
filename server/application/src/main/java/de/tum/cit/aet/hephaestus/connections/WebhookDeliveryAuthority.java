package de.tum.cit.aet.hephaestus.connections;

import java.util.UUID;

/**
 * Whether a stored webhook delivery still has the authority of its connection. The receiver admits a delivery only from
 * a webhook that the connection holds, and records the proof with it. A later replacement of the webhook keeps that
 * authority, because the provider does not send the delivery again. A disconnect ends it, also when the same
 * connection is connected again.
 */
public interface WebhookDeliveryAuthority {
    /**
     * What the receiver proved under the connection's lifecycle lock.
     *
     * @param registration        the registration that the delivering webhook belonged to
     * @param lifecycleGeneration the connection's lifecycle at that time
     */
    record Proof(UUID registration, long lifecycleGeneration) {}

    /** The caller holds the connection's lifecycle lock, so the answer holds until its transaction ends. */
    boolean holds(long workspaceId, long connectionId, Proof proof);
}
