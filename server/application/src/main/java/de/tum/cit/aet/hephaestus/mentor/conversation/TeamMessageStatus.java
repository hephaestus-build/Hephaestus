package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/** Whether the mentor wrote content for its message. A member's message has no status. */
public enum TeamMessageStatus implements Lifecycle<TeamMessageStatus> {
    COMPOSED,
    NOT_COMPOSED;

    /** A status is set with its message and never changes. */
    @Override
    public boolean canTransitionTo(TeamMessageStatus next) {
        return false;
    }
}
