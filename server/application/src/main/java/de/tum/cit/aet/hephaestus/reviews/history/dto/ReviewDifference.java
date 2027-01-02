package de.tum.cit.aet.hephaestus.reviews.history.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Whether one side of a review differs from its baseline.")
public enum ReviewDifference {
    SAME,
    CHANGED
}
