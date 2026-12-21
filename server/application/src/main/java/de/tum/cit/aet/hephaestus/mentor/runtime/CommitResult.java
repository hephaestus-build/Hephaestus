package de.tum.cit.aet.hephaestus.mentor.runtime;

/** What a commit did with the held attempt. */
public sealed interface CommitResult {
    /** The attempt ended for {@code end}; the request is in {@code request}, which a fenced end leaves unchanged. */
    record Settled(MentorAttempt.EndReason end, MentorRequest.State request) implements CommitResult {}

    /** The work's part of a review was stored, and the lease still holds the attempt for the person's page. */
    record WorkKept() implements CommitResult {}

    /** The lease was no longer held, or the owner's writes are refused: nothing was written. */
    record Lost() implements CommitResult {}
}
