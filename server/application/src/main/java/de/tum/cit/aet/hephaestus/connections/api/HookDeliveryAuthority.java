package de.tum.cit.aet.hephaestus.connections.api;

import java.util.UUID;

/**
 * Whether a stored hook delivery still has the authority of its connection. The receiver admits a delivery only from
 * a hook that the connection holds, and records the proof with it. A later replacement of the hook keeps that
 * authority, because the provider does not send the delivery again. A disconnect ends it, also when the same
 * connection is connected again.
 */
public interface HookDeliveryAuthority {
    /**
     * What the receiver proved under the connection's lifecycle lock.
     *
     * @param registration        the registration that the delivering hook belonged to
     * @param lifecycleGeneration the connection's lifecycle at that time
     */
    record Proof(UUID registration, long lifecycleGeneration) {}

    /** The caller holds the connection's lifecycle lock, so the answer holds until its transaction ends. */
    boolean holds(long workspaceId, long connectionId, Proof proof);
}
