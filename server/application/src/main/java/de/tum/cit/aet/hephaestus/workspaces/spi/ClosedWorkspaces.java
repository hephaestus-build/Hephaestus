package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.time.Instant;
import java.util.List;

/** The closed workspaces ({@link WorkspaceClosing}) that wait for an owner to decide on their data. */
public interface ClosedWorkspaces {
    /** The closed workspaces without an erasure date that no owner deleted, by id. */
    List<Undecided> undecided();

    /** @param reopens whether a new installation on the same account reopens the workspace */
    record Undecided(long workspaceId, Instant closedAt, boolean reopens) {}
}
