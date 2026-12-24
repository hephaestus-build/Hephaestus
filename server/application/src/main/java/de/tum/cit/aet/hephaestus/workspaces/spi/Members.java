package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Asks {@link ServingRequest} for work, with the facts as they are committed now. The caller names the work by ids and
 * compares nothing of a person or a workspace itself.
 */
public interface Members {
    /** Whether the work may go on now. It takes no lock, so the facts can change right after it. */
    ServingAnswer mayServe(Work work);

    /**
     * As {@link #mayServe}, and what the answer rests on stays as it is until the caller's transaction ends: a leave, a
     * block, a new AI choice and a pause then commit after the caller. It share-locks the workspace, the accounts and the
     * memberships in this order, and a team question also locks the team. It waits for no lock, so a row that another
     * transaction changes now answers {@link WaitReason#BUSY}. The caller then lets its transaction end and asks again
     * later. Requires a transaction.
     */
    ServingAnswer mayServeHeld(Work work);

    /**
     * Work that somebody asked for. Both questions refuse a use that does not fit the audience with an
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

    /** A project team, and the member who asks. Without an asker the work is a review for the team. */
    record Team(@Nullable Asker asker) implements Audience {}

    record Nobody() implements Audience {}

    record Asker(UUID teamId, long accountId) {}
}
