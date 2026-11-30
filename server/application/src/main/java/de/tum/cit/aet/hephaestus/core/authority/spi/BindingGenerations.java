package de.tum.cit.aet.hephaestus.core.authority.spi;

import java.util.Optional;

/**
 * The authorization generation of a workspace's Slack connection (ADR 0134 decision 2). A reconnect, a credential
 * replacement, a disconnect or another team raises it; a key rotation does not. The integration module owns it.
 */
public interface BindingGenerations {

    /**
     * The binding's team and generation while the connection is active, with its guard row share-locked until the
     * caller's transaction ends: every binding change then commits after the caller. Empty while the connection is not
     * active or has no guard. It locks neither the connection nor any source row. The lock does not wait: a writer that
     * holds the row fails the call with a {@code PessimisticLockingFailureException}, and the caller rolls back and
     * retries. MANDATORY.
     */
    Optional<Held> holdActive(long workspaceId, long connectionId);

    /** A binding as its guard holds it. */
    record Held(String teamId, long generation) {}
}
