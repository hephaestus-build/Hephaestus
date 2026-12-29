package de.tum.cit.aet.hephaestus.reviews.job;

/** Why a review could not give its results to the board writer. */
public enum FeedbackProducerReason {
    EVENT_MISMATCH,
    WORKSPACE_INACTIVE,
    NOT_REQUESTED,
    BOARD_REVIEWS_OFF,
    NO_CURRENT_BOARD
}
