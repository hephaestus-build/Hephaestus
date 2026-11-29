package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Who a project team's work reaches (ADR 0165), for a module that does not depend on the one that owns teams. A reader
 * that finds no implementation refuses.
 */
public interface ProjectTeamMembership {
    /**
     * Whether the account is now a member of the team and of its workspace. A workspace role grants nothing: an owner or
     * an admin outside the team gets false. A team of another workspace, a removed team and an unknown id get false.
     * It does not read the account's status: a caller that needs an active account checks that.
     */
    default boolean isCurrentMember(long workspaceId, UUID teamId, long accountId) {
        return currentMembershipStart(workspaceId, teamId, accountId).isPresent();
    }

    /**
     * When the account's current membership of the team began. A leave deletes the membership, so after a rejoin this
     * is the latest join. Empty wherever {@link #isCurrentMember} is false.
     */
    Optional<Instant> currentMembershipStart(long workspaceId, UUID teamId, long accountId);
}
