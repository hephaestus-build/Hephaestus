package de.tum.cit.aet.hephaestus.context.connections.contract;

/** Holds the connection that a delivery reached. */
public interface EventConnections {
    /**
     * Checks the reference and holds its connection until the caller's transaction ends.
     * Requires an active transaction. A false answer means the proved GitLab connection is gone.
     * A suspended workspace interrupts the caller with a pause, also at a write.
     * The inbox keeps the event until the workspace resumes.
     */
    boolean holds(Event.Connection connection);
}
