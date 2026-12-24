package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;

/** How a measurement ended that did not complete. */
public enum MeasuredStatus {
    FAILED,
    TIMED_OUT;

    /** The status that the job of such a measurement ends with. */
    ReviewJobStatus jobStatus() {
        return switch (this) {
            case FAILED -> ReviewJobStatus.FAILED;
            case TIMED_OUT -> ReviewJobStatus.TIMED_OUT;
        };
    }
}
