package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;

/** What a sealed review's own job recorded at its seal. The review runtime implements it; database only. */
public interface ReviewSeals {
    /**
     * Whether the review is pinned to {@code producer} and the job {@link SealedReviewRef#jobId()} of that review still
     * holds the admission {@link SealedReviewRef#admissionDigest()}. A later job of the review does not count. MANDATORY.
     */
    boolean sealedFor(SealedReviewRef review, FeedbackProducer producer);
}
