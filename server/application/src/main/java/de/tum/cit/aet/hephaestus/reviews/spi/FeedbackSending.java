package de.tum.cit.aet.hephaestus.reviews.spi;

/** Answers for one workspace whether it sends feedback. The module that sends the feedback stores the setting. */
public interface FeedbackSending {

    /** The answer needs no bound owner: a review is recorded for a person, for a board or for a workspace. */
    State of(long workspaceId);

    /**
     * @param pauses how often sending was paused. A review keeps the count of its start, and its feedback is sent only
     *     while the two are equal.
     */
    record State(PracticeDeliveryStatus status, long pauses) {}
}
