package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public enum FeedbackStopReason {
    VOLUME_CAPPED,
    COMPOSER_WITHHELD,
    NOTHING_NEW,
    REPEATS_DELIVERED_NOTE,
    REACTED_DISAGREE,
    REACTED_NOT_APPLICABLE,
    CONVERSATION_EXPIRED,
    DELIVERY_UNCONFIRMED,
    ITEM_GONE,
    /** Hephaestus may no longer read the work, for example after its access or connection ended. */
    ITEM_NOT_VISIBLE,
    /** Consent to read the work ended, for example in a Slack channel. */
    CONSENT_WITHHELD,
    ITEM_CLOSED,
    ITEM_MERGED,
    ITEM_STATE_INELIGIBLE,
    ISSUE_SNAPSHOT_CHANGED,
    PUBLIC_SUBJECT_INELIGIBLE,
    NO_AI,
    DELIVERY_OFF,
    PERSON_SUPPRESSED,
    RECIPIENT_UNAVAILABLE,
    EMPTY_AFTER_SANITIZE,
    INSTANCE_SILENCED,
    FEEDBACK_OFF,
    /** The practice is On request: its feedback waits until the person asks, and never appears on the work. */
    FEEDBACK_ON_REQUEST,
    WORKSPACE_DISABLED,
    WORKSPACE_DELIVERY_PAUSED,
    /** History only: some review setting changed after the review started. No code writes it, and old rows keep it. */
    STALE_ROLLOUT_REVISION,
    OUTSIDE_CURRENT_SCOPE,
    /** History only: Approve first ended, so nothing writes it. Stored rows keep it. */
    APPROVAL_STALE,
    /** History only: Approve first ended, so nothing writes it. Stored rows keep it. */
    PRACTICE_REQUIRES_APPROVAL,
    /**
     * Approve first ended at the cutover before this draft was sent, so it was never posted. Its Results and private
     * feedback stay.
     */
    APPROVAL_RETIRED,
    /** A copy on the work is turned off for this scope. Its Results and private feedback stay. */
    WORK_COPY_OFF,
    BACKFILL_QUIET,
    RESULT_MARKED_INCORRECT,
    /** Hephaestus could not confirm that the result still applied. The reason can be a failed read. */
    REVIEWED_VERSION_CHANGED,
    WORK_CHANGED,
    PRACTICE_CHANGED,
    WORK_AND_PRACTICE_CHANGED,
    SOURCE_BRANCH_MISSING,
    REVIEW_CANCELLED,
    EVIDENCE_NOT_PERMITTED,
    NO_EVIDENCE,
    UNCORROBORATED,
    PUBLIC_HISTORY_CHANGED,
    PUBLIC_DELIVERY_UNRESOLVED,
    STEP_LIMIT,
    NOT_COMPOSED,
    /**
     * Only a staff read or a research dataset reports it, and no row stores it: it stands for
     * {@link #READ_AS_NOT_SENT_AGAIN}.
     */
    NOT_SENT_AGAIN,
    /**
     * The review's seal sent the copy on its own, and its first write had not started by {@link OnWorkCopyDeadline}.
     */
    DEADLINE_PASSED,
    /** A restore check held the copy past its deadline. */
    RESTORE_HELD,
    /**
     * The quiet edit was not sent: its lineage's oldest revision passed the retention cutoff after the edit was decided
     * (ADR 0184 rule 5). The next review posts new feedback instead.
     */
    LINEAGE_CLOSED,
    /**
     * Another account than the workspace's current one wrote the comment, so Hephaestus did not change it. After a
     * withdrawal, a copy that is still posted carries this reason.
     */
    WRITTEN_BY_ANOTHER_ACCOUNT,
    /**
     * An admin stopped the practice. Feedback of a review from before the stop stays unsent, also after a resume.
     */
    PRACTICE_STOPPED;

    /** An end or a failed read alone establishes neither change. */
    public static FeedbackStopReason versionChange(boolean work, boolean practice) {
        if (work) return practice ? WORK_AND_PRACTICE_CHANGED : WORK_CHANGED;
        return practice ? PRACTICE_CHANGED : REVIEWED_VERSION_CHANGED;
    }

    /** The reasons that make a copy on the work out of date. */
    public static final Set<FeedbackStopReason> WORK_MOVED_ON = Collections.unmodifiableSet(EnumSet.of(
            ITEM_GONE,
            ITEM_CLOSED,
            ITEM_MERGED,
            ITEM_STATE_INELIGIBLE,
            ISSUE_SNAPSHOT_CHANGED,
            REVIEWED_VERSION_CHANGED,
            WORK_CHANGED,
            PRACTICE_CHANGED,
            WORK_AND_PRACTICE_CHANGED,
            SOURCE_BRANCH_MISSING));

    /**
     * The withholdings of a copy on the work that its person may learn of, although {@link FeedbackState#WITHHELD} is
     * not {@link FeedbackState#VISIBLE_TO_DEVELOPER}: outcomes of the system, not a decision of an admin or a
     * policy. The person's card of the copy shows them; every other reason stays hidden.
     */
    public static final Set<FeedbackStopReason> SHOWN_TO_PERSON = Collections.unmodifiableSet(EnumSet.of(
            DEADLINE_PASSED, NOT_COMPOSED, COMPOSER_WITHHELD, PUBLIC_HISTORY_CHANGED, PUBLIC_DELIVERY_UNRESOLVED));

    /**
     * What a person answered or set for themselves is private (ADR 0125 decision 1). So for every reader but the person,
     * those reasons read as one with reasons that no person caused. A narrower group would still say that the person
     * answered or changed a setting.
     */
    public static final Set<FeedbackStopReason> READ_AS_NOT_SENT_AGAIN = Collections.unmodifiableSet(EnumSet.of(
            REACTED_DISAGREE,
            REACTED_NOT_APPLICABLE,
            NOTHING_NEW,
            REPEATS_DELIVERED_NOTE,
            COMPOSER_WITHHELD,
            NO_AI,
            DELIVERY_OFF,
            PERSON_SUPPRESSED,
            RECIPIENT_UNAVAILABLE,
            CONSENT_WITHHELD));

    /** The reason as a reader other than the person gets it. */
    public FeedbackStopReason withoutPrivateCause() {
        return READ_AS_NOT_SENT_AGAIN.contains(this) ? NOT_SENT_AGAIN : this;
    }
}
