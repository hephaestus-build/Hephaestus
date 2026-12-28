package de.tum.cit.aet.hephaestus.reviews.spi;

/** Which producer a sealed review hands its outcomes to, chosen once at seal (ADR 0160). */
public enum FeedbackProducer {
    /** The review writes feedback about a person's work. */
    LEGACY,
    /** Stored on earlier reviews that used the person's mentor. */
    MENTOR,
    /** Stored on earlier reviews that only asked for a comment on the work. */
    WORK_PLACE,
    /** The mentor writes one feedback for everybody who opens the reviewed board (ADR 0165). */
    BOARD,
    /**
     * Only the sealed observations, with no composed feedback. The seal records why, for example a current member whose
     * AI choice does not admit the mentor.
     */
    OBSERVATIONS
}
