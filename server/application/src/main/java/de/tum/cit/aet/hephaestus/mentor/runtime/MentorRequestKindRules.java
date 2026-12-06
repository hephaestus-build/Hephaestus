package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import java.util.List;
import java.util.Optional;

/**
 * What one request kind adds to the runtime's prepare and commit, for every owner: the request and attempt rows carry
 * the owner ({@link MentorRequest#owner()}). One bean per kind. A kind with no bean is never admitted. Each method runs
 * in the caller's transaction, after the request and attempt locks, and may lock only what comes after them.
 */
interface MentorRequestKindRules {
    MentorRequest.Kind kind();

    /** The route for a prepared attempt that has none frozen yet. */
    RouteAdmission admit(MentorRequest request, MentorAttempt attempt);

    /** Why the request's owner may no longer have it answered, as the request's end, or empty when it may. */
    Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt);

    /**
     * The kind's own packet sections for a prepared attempt, read in the prepare's transaction, each with its basis edge
     * recorded before the packet leaves. {@code []} when the kind has none.
     */
    List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt);

    /** Whether what the attempt read is still current for {@code outcome}, for the request's audience and scope. */
    boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome);

    /**
     * Writes what the commit's outcome carries, inside the commit's transaction and after its writes: on every end of a
     * held attempt, never on a lost one. {@code end} is how this commit ended the attempt, and {@code state} is the
     * request's state after the commit, which a fenced end leaves as another writer settled it: only an attempt that
     * this commit ended {@code ANSWERED} wrote the request's answer. Throwing rolls the whole commit back.
     */
    void committed(
            MentorRequest request,
            MentorAttempt attempt,
            Outcome outcome,
            MentorAttempt.EndReason end,
            MentorRequest.State state);

    /**
     * Writes what a request carries when it settled with no outcome: the control pass ended it, or its prepare was
     * refused. It runs in that transaction, after its writes. Throwing rolls the whole transaction back.
     */
    void settled(MentorRequest request, MentorRequest.State state);
}
