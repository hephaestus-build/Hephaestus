package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/** What Hephaestus said after a review, for one audience. */
public enum ReviewFeedbackState implements Lifecycle<ReviewFeedbackState> {
    /** The review ended, and its feedback is still to be written. */
    OPEN,
    /**
     * At least one text was stored. What became of it stands on its own rows. On the work, a text that was withheld at
     * once does not count, and this state never says that a text is on the work now: it can wait, or be stopped later.
     */
    FEEDBACK,
    /** The audience gets nothing, for the reason of the record. */
    SILENT;

    /** A text that is written later replaces a reason, except for a board. A reason never replaces a text. */
    @Override
    public boolean canTransitionTo(ReviewFeedbackState next) {
        return switch (this) {
            case OPEN -> next != OPEN;
            case SILENT -> next == FEEDBACK;
            case FEEDBACK -> false;
        };
    }
}
