package de.tum.cit.aet.hephaestus.reviews.runs.spi;

/** Answers for one workspace whether comments on work may leave. Mentoring stores the switches. */
public interface FeedbackSending {

    /** The answer needs no bound owner: a review is recorded for a person, for a board or for a workspace. */
    State of(long workspaceId);

    /**
     * @param on whether comments on work may leave now
     * @param offForOrganization whether they are off because of the organization
     * @param timesOff how often this was turned off. A review keeps the number of its start, and its feedback is sent only
     *     while the two are equal
     */
    record State(boolean on, boolean offForOrganization, long timesOff) {}
}
