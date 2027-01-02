package de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;

/**
 * The authorization generation of a workspace's Slack connection (ADR 0134 decision 2). A reconnect, a credential
 * replacement, a disconnect, another team or its workspace leaving active raises it; a key rotation does not. The
 * integration module owns it.
 */
public interface BindingGenerations {

    /**
     * The binding's team and generation while the connection is active, with the connection row share-locked until the
     * caller's transaction ends: every binding change then commits after the caller. Missing while the connection is
     * not active or has no team. The lock does not wait: {@link Hold.Busy} while another transaction writes the
     * connection or receives an event through it. MANDATORY.
     */
    Hold<ActiveBinding> holdActive(long workspaceId, long connectionId);

    /** A binding as its connection stores it. */
    record ActiveBinding(String teamId, long generation) {}
}
