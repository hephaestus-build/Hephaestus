package de.tum.cit.aet.hephaestus.agentruns.practices.spi;

import java.util.Collection;

/**
 * Takes back the credentials of conversation sandboxes in the transaction that changes what their turns may read, or in
 * an own transaction without one. The reaper deletes the sandboxes later.
 */
public interface ConversationSandboxAccess {
    /** Revokes every live conversation sandbox of the workspace. */
    void revokeAll(long workspaceId);

    /** Revokes the live conversation sandboxes of these run subjects; an empty collection revokes nothing. */
    void revoke(long workspaceId, Collection<String> subjects);
}
