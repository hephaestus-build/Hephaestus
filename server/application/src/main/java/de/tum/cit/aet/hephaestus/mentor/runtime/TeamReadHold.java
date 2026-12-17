package de.tum.cit.aet.hephaestus.mentor.runtime;

import java.util.List;

/** What {@link MentorTeamAttempts#holdForRead} holds for a team's read, or why the read may not run. */
public sealed interface TeamReadHold {
    /** The read may run. {@code members} are the team's current members, locked, in account id order. */
    record Held(List<Long> members) implements TeamReadHold {}

    /** The lease no longer holds the attempt, a review is held or gone, or a member joined: nothing was written. */
    record Lost() implements TeamReadHold {}

    /** The team may no longer have the request answered, for {@code reason}; the commit ends it so. */
    record Refused(MentorRequest.EndReason reason) implements TeamReadHold {}
}
