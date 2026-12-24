package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;
import java.util.SortedSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Learns that a review of one item ended, in the transaction that ends it, which holds the review. It is called last:
 * an implementation may take a person's write fence after the item's lock, and it calls no provider. A failure rolls the
 * end of the review back. No scan and no trial is told, because neither gives anybody feedback.
 */
public interface ReviewEnded {
    void reviewEnded(End end);

    /**
     * How the review ended.
     *
     * @param itemKind the kind of the reviewed item, or null when the item cannot be read any more
     * @param people the accounts that its practices are about, without the practices that name nobody or several people
     *     and those that selection left out
     * @param notMet the accounts whose results in this review say that a practice was not met
     */
    record End(
            long workspaceId,
            UUID reviewId,
            boolean forTeam,
            @Nullable ItemKind itemKind,
            ReviewStatus status,
            @Nullable ReviewStopReason stopReason,
            SortedSet<Long> people,
            Set<Long> notMet) {}
}
