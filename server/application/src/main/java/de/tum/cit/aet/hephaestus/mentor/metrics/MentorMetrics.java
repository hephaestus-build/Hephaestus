package de.tum.cit.aet.hephaestus.mentor.metrics;

public final class MentorMetrics {

    /**
     * A mentor authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "mentor.authority.busy";

    private MentorMetrics() {}
}
