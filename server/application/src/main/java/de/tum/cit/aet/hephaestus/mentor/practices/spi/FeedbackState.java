package de.tum.cit.aet.hephaestus.mentor.practices.spi;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public enum FeedbackState {
    /** History only: Approve first ended. Nothing moves feedback here, and stored rows keep it. */
    AWAITING_APPROVAL,
    READY,
    DELIVERED,
    UNCONFIRMED,
    WITHHELD,
    /** History only: an admin rejected the draft before Approve first ended. Stored rows keep it. */
    REJECTED,
    REPLACED,
    FAILED;

    /**
     * The states of feedback that the developer it is about may learn of, on their own pages and through Hephaestus. A
     * proposal that waited for approval, a rejection, a withholding and a replacement stay with the workspace admins:
     * their state alone would disclose a proposal or a decision that the developer was not shown. The one exception is a
     * withholding of a copy on the work for a reason in {@link FeedbackStopReason#PERSON_ACTIONABLE}, which the person's
     * card of the copy shows.
     */
    public static final Set<FeedbackState> VISIBLE_TO_DEVELOPER =
            Collections.unmodifiableSet(EnumSet.of(READY, DELIVERED, UNCONFIRMED, FAILED));
}
