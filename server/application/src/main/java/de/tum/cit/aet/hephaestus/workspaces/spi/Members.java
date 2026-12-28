package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Instant;
import java.util.Set;

/**
 * Asks {@link ServingRequest} for work, with the facts as they are committed now. The caller names the work by ids and
 * compares nothing of a person or a workspace itself. It also holds the membership of a person who asks for new work.
 */
public interface Members {
    /** Whether the work may go on now. It takes no lock, so the facts can change right after it. */
    ServingAnswer mayServe(Work work);

    /**
     * As {@link #mayServe}, and what the answer rests on stays as it is until the caller's transaction ends: a leave, a
     * block, a new AI choice and a pause then commit after the caller. It share-locks the workspace, the accounts and the
     * memberships in this order. It waits for no lock. If another transaction changes one of these rows now, the answer
     * is {@link WaitReason#BUSY}, whatever else holds, because every other answer can change with that row. The caller
     * then lets its transaction end and asks again later. Requires a transaction.
     */
    ServingAnswer mayServeHeld(Work work);

    /**
     * As {@link WorkspaceLocks#holdMember}, but it does not wait. {@link WorkspaceLocks.Hold#BUSY} while another
     * transaction holds the membership row to change it, such as a leave that has not committed, or holds the workspace
     * row to delete it. A leave that changes the row later has a later time than every time of the database that the
     * caller takes after this call. It first takes the key of the workspace, as {@link WorkspaceLocks#tryHoldKey} does,
     * so a caller that then writes rows of the workspace never waits for a transaction that waits for this membership.
     */
    WorkspaceLocks.Hold tryHold(long workspaceId, long accountId);

    /**
     * Work that somebody asked for. Both questions about it refuse a use that does not fit the audience with an
     * {@link IllegalArgumentException}.
     *
     * @param requestedAt when the work was asked for
     */
    record Work(long workspaceId, Audience audience, ServingUse use, Instant requestedAt) {}

    /** For whom the work is. */
    sealed interface Audience {}

    record People(Set<Long> accountIds) implements Audience {
        public People {
            accountIds = Set.copyOf(accountIds);
        }
    }

    /** A board that a review reads. It is about nobody, and it goes on for the member who asked. */
    record Board(long askedBy) implements Audience {}

    record Nobody() implements Audience {}
}
