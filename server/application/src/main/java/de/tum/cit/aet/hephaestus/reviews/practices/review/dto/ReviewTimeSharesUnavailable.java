package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(
        description = "Why the stage shares are null. WITHHELD means the breakdown has a withheld count."
                + " RETRIED means earlier attempt times are unavailable."
                + " NO_MEASURED_TIME means there is no positive measured stage time.")
public enum ReviewTimeSharesUnavailable {
    WITHHELD,
    RETRIED,
    NO_MEASURED_TIME
}
