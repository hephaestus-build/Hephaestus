package de.tum.cit.aet.hephaestus.practices.spi;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What the trials of a practice text say about its question: what the model is asked, which the review digest covers.
 * When trials of one question ended differently, the state that comes last here counts.
 */
@Schema(name = "PracticeTrialState")
public enum PracticeTrialState {
    NOT_TRIED,
    RUNNING,
    /** Every trial that ended was refused, stopped or failed. */
    NO_ANSWER,
    /** A trial completed, and its answer was accepted. */
    ANSWERED
}
