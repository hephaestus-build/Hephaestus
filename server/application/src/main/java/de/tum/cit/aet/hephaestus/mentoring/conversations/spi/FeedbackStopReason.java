package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/** Why Hephaestus may not say something on the work now. */
public enum FeedbackStopReason {
    ITEM_GONE,
    /** Hephaestus may no longer read the work, for example after its access or connection ended. */
    ITEM_NOT_VISIBLE,
    /** Consent to read the work ended, for example in a Slack channel. */
    CONSENT_WITHHELD,
    ITEM_CLOSED,
    ITEM_MERGED,
    ITEM_STATE_INELIGIBLE,
    NO_AI,
    DELIVERY_OFF,
    PERSON_SUPPRESSED,
    RECIPIENT_UNAVAILABLE,
    INSTANCE_SILENCED,
    WORKSPACE_DISABLED,
    WORKSPACE_DELIVERY_PAUSED,
    OUTSIDE_CURRENT_SCOPE,
    BACKFILL_QUIET,
    WORK_CHANGED,
    REVIEW_CANCELLED,
    UNCORROBORATED
}
