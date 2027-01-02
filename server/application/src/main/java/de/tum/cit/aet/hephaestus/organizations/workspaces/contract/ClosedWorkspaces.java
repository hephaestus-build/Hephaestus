package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

import java.time.Instant;
import java.util.List;

/**
 * The closed workspaces ({@link de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AccountWorkspaces#close}) that wait for an
 * owner to decide on their data.
 */
public interface ClosedWorkspaces {
    /** The closed workspaces without an erasure date that no owner deleted, by id. */
    List<Undecided> undecided();

    record Undecided(long workspaceId, Instant closedAt) {}
}
