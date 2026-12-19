package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

/** The repair of a review's feedback on the work, as a review run and a review start see it. */
public interface ReviewFeedbackRepairs {
    /** Whether the review's feedback on the work still waits for a repair that a composition resumes. */
    boolean pending(long workspaceId, UUID reviewId);

    /** Records on the review's feedback on the work that its repair stopped, and why. */
    void stop(long workspaceId, UUID reviewId, String reason);
}
