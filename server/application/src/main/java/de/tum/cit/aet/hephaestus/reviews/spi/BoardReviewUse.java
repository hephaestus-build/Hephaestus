package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Set;
import java.util.UUID;

/** Whether the requester still authorizes a board review to supply feedback. */
public interface BoardReviewUse {
    /** Held checks require a transaction and retain the membership and account locks. */
    BoardUse boardUse(long workspaceId, UUID reviewId, boolean held);

    sealed interface BoardUse permits Allowed, Refused {}

    record Allowed(Set<DataHandlingTier> models) implements BoardUse {
        public Allowed {
            models = Set.copyOf(models);
        }

        @Override
        public String toString() {
            return "Allowed";
        }
    }

    enum Refused implements BoardUse {
        WAIT,
        BOARD_REVIEWS_OFF,
        CONSENT_CHANGED,
        AUTHORIZATION_CHANGED
    }
}
