package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

/** Checks the current MCP request again before a tool returns data that requires write access. */
public interface McpWriteAccess {
    void requireCurrentAdmin(long workspaceId, String workspaceSlug, long accountId);
}
