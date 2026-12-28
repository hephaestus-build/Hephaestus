package de.tum.cit.aet.hephaestus.mentor.runtime;

/** What {@link MentorBoardAttempts#holdForRead} holds for a board's read, or why the read may not run. */
public sealed interface BoardReadHold {
    /** The read may run. */
    record Held() implements BoardReadHold {}

    /** The lease no longer holds the attempt, or a review is held or gone: nothing was written. */
    record Lost() implements BoardReadHold {}

    /** The board may no longer have the request answered, for {@code reason}; the commit ends it so. */
    record Refused(MentorRequest.EndReason reason) implements BoardReadHold {}
}
