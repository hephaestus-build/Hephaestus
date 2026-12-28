package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** Whether the requester still authorizes a board review to supply feedback. */
public interface BoardReviewUse {
    /** Held checks require a transaction and retain the membership and account locks. */
    BoardUse boardUse(long workspaceId, UUID reviewId, boolean held);

    enum BoardUse {
        ALLOWED,
        WAIT,
        BOARD_REVIEWS_OFF,
        CONSENT_CHANGED,
        AUTHORIZATION_CHANGED
    }
}
