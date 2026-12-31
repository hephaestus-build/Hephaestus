package de.tum.cit.aet.hephaestus.mentoring.feedback;

/** Feedback that waits for a decision of a session, and that got none in time. */
public interface OverdueFeedback {
    /** Ends each wait that took too long, each in a transaction of its own. It writes no text for a person. */
    void end();
}
