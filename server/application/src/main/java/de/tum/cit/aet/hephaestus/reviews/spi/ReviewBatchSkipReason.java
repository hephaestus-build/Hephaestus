package de.tum.cit.aet.hephaestus.reviews.spi;

/** Why a scheduled review batch or a backfill advanced past a target without submitting a review. */
public enum ReviewBatchSkipReason {
    BOT_AUTHOR,
    BOT_REVIEWER,
    GATE_WITHHELD,
    ITEM_INELIGIBLE,
    ITEM_NOT_VISIBLE,
    NO_ACTIVE_PRACTICE,
    OUT_OF_REVIEW_SCOPE,
    PRACTICES_DISABLED,
    REF_UNSUPPORTED,
    REQUEST_CONFLICT,
    SOURCE_UNAVAILABLE
}
