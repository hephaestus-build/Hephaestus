package de.tum.cit.aet.hephaestus.accounts.auth.spi;

/** Checks the current MCP request again before a tool returns data that requires write access. */
public interface McpWriteAccess {
    /** An optional part of a read can stay out without challenging the client for a wider grant. */
    boolean permitsCurrentAdmin(long workspaceId, String workspaceSlug, long accountId);

    void requireCurrentAdmin(long workspaceId, String workspaceSlug, long accountId);
}
