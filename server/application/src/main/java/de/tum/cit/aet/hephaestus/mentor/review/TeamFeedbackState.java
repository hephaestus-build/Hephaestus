package de.tum.cit.aet.hephaestus.mentor.review;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/** Whether a team review's feedback reached its team. */
public enum TeamFeedbackState implements Lifecycle<TeamFeedbackState> {
    DELIVERED,
    WITHHELD;

    /** The outcome is recorded once and never changes. */
    @Override
    public boolean canTransitionTo(TeamFeedbackState next) {
        return false;
    }
}
