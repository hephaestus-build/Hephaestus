package de.tum.cit.aet.hephaestus.context.connections.contract;

import org.jspecify.annotations.Nullable;

/** The identity of stored work. It survives a disconnect and grants no access. Tool names match Event.tool(). */
public record Connection(
        long workspaceId,
        long connectionId,
        String tool,
        @Nullable String providerAccountId) {
    /** The generations that authorized a read. A repository change alone does not end the grant. */
    public record Grant(Connection connection, long lifecycleGeneration, long credentialGeneration) {}
}
