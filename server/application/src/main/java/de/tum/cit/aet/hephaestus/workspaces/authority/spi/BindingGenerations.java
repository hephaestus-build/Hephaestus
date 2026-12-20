package de.tum.cit.aet.hephaestus.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;

/**
 * The authorization generation of a workspace's Slack connection (ADR 0134 decision 2). A reconnect, a credential
 * replacement, a disconnect or another team raises it; a key rotation does not. The integration module owns it.
 */
public interface BindingGenerations {

    /**
     * The binding's team and generation while the connection is active, with its guard row share-locked until the
     * caller's transaction ends: every binding change then commits after the caller. Missing while the connection is
     * not active or has no guard. It locks neither the connection nor any source row. The lock does not wait:
     * {@link Hold.Busy} while a writer holds the row. MANDATORY.
     */
    Hold<ActiveBinding> holdActive(long workspaceId, long connectionId);

    /** A binding as its guard holds it. */
    record ActiveBinding(String teamId, long generation) {}
}
