package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a read shows of a review's content (ADR 0167 decision 3). Only SHOWN carries practices and outcome counts. A
 * HIDDEN read still carries the review's status, times, cost, setup and coverage, and two counts that hold no text and
 * no outcome: its pieces of feedback per state, and a developer's assignments per process state (judged, reused,
 * withheld, pending).
 */
@Schema(
        description = "What this read shows of the review's content. HIDDEN: a team review whose team the reader may"
                + " not read; status, times, cost, setup and coverage are shown. UNAVAILABLE: the submitted"
                + " version that the review read is no longer available, so no evidence, outcome or count is shown."
                + " In both, practices is empty and results is null.")
public enum ReviewContentState {
    SHOWN,
    HIDDEN,
    UNAVAILABLE;
}
