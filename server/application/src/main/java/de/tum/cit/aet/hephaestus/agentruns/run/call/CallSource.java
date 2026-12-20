package de.tum.cit.aet.hephaestus.agentruns.run.call;

/** Whose attempt a model call belongs to. */
public enum CallSource {
    /** A review job's attempt, also while its run composes. */
    REVIEW,
    /** A conversation turn's attempt. */
    TURN,
    /** A mentor attempt, which has no run: its lease holds it. */
    MENTOR
}
