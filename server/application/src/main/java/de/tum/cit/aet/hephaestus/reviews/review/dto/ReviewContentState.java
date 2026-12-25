package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a read shows of a review's content (ADR 0167 decision 3). Only SHOWN carries practices and outcome counts. A
 * HIDDEN read carries the review's status, cost, setup, and coverage by process state, and its times as UTC days (ADR
 * 0125 decision 14).
 */
@Schema(
        description = "What this read shows of the review's content. HIDDEN: an administrator sees"
                + " a review of a team they are not in, or another member's private review, only by its"
                + " setup, status, cost, and coverage by process state. Each of its times is the start"
                + " of its UTC day, and a list sorts and filters it by that day. UNAVAILABLE: the submitted"
                + " version that the review read is no longer available, so no evidence, outcome or count is shown."
                + " In both, practices is empty and results is null.")
@OpenWireCode
public enum ReviewContentState {
    SHOWN,
    HIDDEN,
    UNAVAILABLE;
}
