package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a read shows of a review's content (ADR 0167 decision 3). Only SHOWN carries practices and outcome counts. A
 * HIDDEN read carries the review's status, times, cost, setup, and coverage by process state.
 */
@Schema(
        description = "What this read shows of the review's content. HIDDEN: an administrator outside the team sees"
                + " the review's setup, status, times, cost, and coverage by process state. UNAVAILABLE: the submitted"
                + " version that the review read is no longer available, so no evidence, outcome or count is shown."
                + " In both, practices is empty and results is null.")
public enum ReviewContentState {
    SHOWN,
    HIDDEN,
    UNAVAILABLE;
}
