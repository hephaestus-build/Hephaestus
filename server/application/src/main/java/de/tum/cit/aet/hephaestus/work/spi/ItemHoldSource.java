package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Says why a review of an item must wait, although its source can capture it. */
public interface ItemHoldSource {
    /**
     * Why a review of {@code pinned} must wait now: {@link ReviewRequestReason#COMMIT_AUTHOR_UNKNOWN} or
     * {@link ReviewRequestReason#COMMITS_UNREADABLE}. Empty when nothing holds it. It can fetch from the provider, so the
     * caller holds no transaction. {@code eventId} is the occasion of {@link RetainedOccasions#pinOccasion}, or null.
     */
    Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId);
}
