package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import java.util.UUID;

/** Record a successful tool call against the grant checked for this workspace. */
public interface McpGrantUsage {
    void recordUse(long workspaceId, UUID grantId);
}
