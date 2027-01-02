package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.time.Instant;
import java.util.Optional;

/** When a member joined, for a date that counts from it. */
public interface WorkspaceJoinDate {
    /**
     * The joining time that the account's current membership holds, or empty without a current membership. A person who
     * left and came back keeps their first joining time.
     */
    Optional<Instant> joinedAt(long workspaceId, long accountId);
}
