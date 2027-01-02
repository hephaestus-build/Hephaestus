package de.tum.cit.aet.hephaestus.reviews.runs;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Where one Workflow stands in a review.")
public enum ReviewWorkflowState {
    /** The review still has to answer it. */
    OPEN,
    /** Its run ended. Some of its questions can be without an answer, and then there is a reason. */
    ANSWERED,
    /** The review ended it without an answer. */
    WITHHELD
}
