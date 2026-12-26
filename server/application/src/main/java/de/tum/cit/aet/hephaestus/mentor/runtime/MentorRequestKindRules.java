package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * What one request kind adds to the runtime's prepare and commit, for every owner: the request and attempt rows carry
 * the owner ({@link MentorRequest#owner()}). One bean per kind and owner kind that it {@link #serves}. A request with no
 * bean is never admitted. Each method runs in the caller's transaction, after the request and attempt locks, and may
 * lock only what comes after them.
 */
interface MentorRequestKindRules {
    MentorRequest.Kind kind();

    /**
     * The reviews that a team's commit locks before its request: the request's own review and, for a team answer, each
     * review that the answer cites.
     */
    default List<UUID> teamReviews(UUID review, Outcome outcome) {
        if (!(outcome instanceof Outcome.TeamAnswered(TeamPost post))) return List.of(review);
        return Stream.concat(
                        Stream.of(review),
                        post.sources().stream()
                                .filter(source -> source.kind() == TeamMessageSourceKind.REVIEW)
                                .map(TeamPost.Source::id))
                .distinct()
                .toList();
    }

    /** Whether these rules also hold for a request of the owner kind. */
    default boolean serves(OwnerKind owner) {
        return true;
    }

    /**
     * Takes what the kind locks before the request (RV3 § 4, position 4), in the commit's transaction after the owner
     * row. A row that is gone is not refused here: the kind's authority check ends the request for it.
     */
    void holdSources(long account, UUID request);

    /**
     * Whether the request's input is not final yet, so no attempt may call. The claim then leaves the attempt queued: it
     * takes no lease and spends no claim, and the request's deadline still bounds the wait.
     */
    default boolean waiting(MentorRequest request) {
        return false;
    }

    /**
     * Why the request must end before any attempt of it is leased, or null when a claim may lease it. It reads without
     * a lock, because the claim holds only the team's owner row at that point.
     */
    default MentorRequest.@Nullable EndReason refusedBeforeLease(MentorRequest request) {
        return null;
    }

    /** The route for a prepared attempt that has none frozen yet. */
    RouteAdmission admit(MentorRequest request, MentorAttempt attempt);

    /** Why the request's owner may no longer have it answered, as the request's end, or empty when it may. */
    Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt);

    /**
     * The kind's own packet sections for a prepared attempt, read in the prepare's transaction, each with its basis edge
     * recorded before the packet leaves. {@code []} when the kind has none.
     */
    List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt);

    /**
     * Whether a post with another delivery key already answers the request's source (reply coverage), read under the
     * request lock. A claim then starts no attempt, and a commit posts no answer: the request ends
     * {@code ALREADY_ANSWERED}. False for a kind that has no Slack source, such as a review.
     */
    default boolean answeredElsewhere(MentorRequest request) {
        return false;
    }

    /** Whether what the attempt read is still current for {@code outcome}, for the request's audience and scope. */
    boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome);

    /**
     * Writes what the commit's outcome carries, inside the commit's transaction and after its writes: on every end of a
     * held attempt, never on a lost one. {@code state} is the request's state after the commit, which a fenced end
     * leaves as another writer settled it. {@code request} and {@code attempt} are the rows as they were before the
     * commit's writes. Throwing rolls the whole commit back.
     */
    void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state);

    /**
     * Writes the feedback for the work that a held attempt stores before its end, inside that transaction and after its
     * writes ({@link MentorAttempts#keepWork}). Only a review has such a part. Throwing rolls the transaction back.
     */
    default void workKept(MentorRequest request, Outcome.Reviewed work) {
        throw new IllegalStateException("A " + request.getKind() + " request keeps no work");
    }

    /**
     * Writes what a request carries when it settled with no outcome: the control pass ended it, or its prepare was
     * refused. It runs in that transaction, after its writes. Throwing rolls the whole transaction back.
     */
    void settled(MentorRequest request, MentorRequest.State state);
}
