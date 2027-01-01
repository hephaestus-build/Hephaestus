package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Instant;

/**
 * Ends again, after a database restore, a workspace membership that ended after the recovery point, as the erasure
 * recovery manifest lists it. A membership that the restore lacks, or that is over already, changes nothing. There is no
 * last-owner check: an ownership that moved after the recovery point is lost by design.
 */
public interface RestoredMemberships {
    void forgetJoinLinks();

    /** Who ended a membership. It decides whether provider sync may add the person again. */
    enum EndedBy {
        /** The member left. Provider sync does not bring the membership back; a workspace admin can. */
        PERSON,
        /** An administrator removed the member. Provider sync adds a person that it still lists. An owner stays out. */
        ADMIN,
        /** The provider no longer listed the member. A later provider listing adds the person again. */
        PROVIDER
    }

    /**
     * Ends the standing membership at the given time, with the role source that the live end set.
     *
     * @return whether it ended a membership: false when the restore holds none that is standing
     */
    boolean endAgain(long workspaceId, long accountId, EndedBy endedBy, Instant at);
}
