package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import de.tum.cit.aet.hephaestus.platform.metrics.WorkReason;

/** Why Hephaestus stopped changing a thread. */
public enum FeedbackThreadStopReason {
    /** A person resolved or reopened the thread, or Hephaestus could not prove the change its own. Final. */
    HUMAN_CONTROLLED,
    /** The thread, its note or its work is gone. Final. */
    GONE,
    /** The thread no longer starts with the owned note. Final. */
    UNSUPPORTED,
    /** Another account than the current one wrote the note. A later decision can try again. */
    WRITTEN_BY_ANOTHER_ACCOUNT,
    /** A person replied after the owned note: Hephaestus does not close a conversation that a person continues. Final. */
    REPLIED,
    /** The feedback was withdrawn. */
    WITHDRAWN,
    /** The workspace does not permit feedback delivery from the evidence the change rests on. */
    NOT_PERMITTED,
    /** The work could not be read: its access, connection or consent ended. A later decision can try again. */
    UNAVAILABLE,
    /** The developer's data is held for an account request. */
    PERSON_SUPPRESSED,
    /** The provider did not confirm the change within the action's attempts. */
    FAILED;

    /** A provider that did not confirm a thread change may still have made it. */
    public WorkReason workReason() {
        return switch (this) {
            case FAILED -> WorkReason.THREAD_UNCONFIRMED;
            case UNAVAILABLE -> WorkReason.THREAD_UNAVAILABLE;
            default -> WorkReason.valueOf(name());
        };
    }

    /** Whether no later decision may change the thread again. */
    public boolean isFinal() {
        return this == HUMAN_CONTROLLED || this == GONE || this == UNSUPPORTED || this == REPLIED;
    }
}
