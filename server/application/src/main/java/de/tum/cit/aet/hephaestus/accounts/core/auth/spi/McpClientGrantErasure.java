package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

/** Deletes the MCP client grants of a removed workspace, also while the operator has the MCP endpoint turned off. */
public interface McpClientGrantErasure {

    /** A client that still holds a session is refused from then on, and its next refresh ends the session. */
    void eraseWorkspace(long workspaceId);
}
