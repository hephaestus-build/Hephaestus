package de.tum.cit.aet.hephaestus.reviews.spi;

public enum ScriptRunStatus {
    OK,
    WITHHELD,
    FAILED,
    NOT_REACHED,
    /** Nothing records how the program ended. It can have ended well and lost its report. */
    NOT_FINISHED;
}
