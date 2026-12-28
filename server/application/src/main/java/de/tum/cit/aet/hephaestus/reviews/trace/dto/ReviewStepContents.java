package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** What became of the contents of a step: its loop key, its output and its error. */
@Schema(
        description =
                "STORED: the step has at least one of them, and the reader may open it. EXPIRED: Hephaestus deleted them."
                        + " NONE: the step stored none. UNAVAILABLE: the reader may not open them now.")
public enum ReviewStepContents {
    STORED,
    EXPIRED,
    NONE,
    UNAVAILABLE
}
