package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * What one edge of an attempt's basis names: a review's result, problem or review, a decision, a message, a summary,
 * advice, a handoff, a version, or the person's goal.
 */
public enum BasisKind {
    RESULT,
    PROBLEM,
    REVIEW,
    DECISION,
    MESSAGE,
    SUMMARY,
    ADVICE,
    HANDOFF,
    VERSION,
    /** The account goal: its {@code personal_goal.goal_id}, never its words. */
    GOAL
}
