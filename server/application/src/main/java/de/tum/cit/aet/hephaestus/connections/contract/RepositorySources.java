package de.tum.cit.aet.hephaestus.connections.contract;

import java.util.Optional;

/** The one active repository source of a workspace. The answer contains no key. */
public interface RepositorySources {
    enum Use {
        ACTIVE,
        REQUEST
    }

    record Source(Connection.Grant grant) {}

    /** REQUEST also requires an active workspace and access that the provider has not suspended. */
    Optional<Source> source(long workspaceId, Use use);

    /** Only a newer credential of the same active connection and lifecycle. */
    Optional<Connection.Grant> renewed(Connection.Grant start);
}
