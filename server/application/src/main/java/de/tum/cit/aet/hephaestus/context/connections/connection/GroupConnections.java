package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/** Answered by each provider that connects a workspace to a group of people. */
public interface GroupConnections {
    IntegrationKind kind();

    /** Whether the workspace has, or had, a connection to a group: its namespace is a group's, not a person's. */
    boolean belongsToGroup(long workspaceId);
}
