package de.tum.cit.aet.hephaestus.context.entities.items.spi;

public enum ReviewRequestReason {
    GATE_WITHHELD,
    COOLDOWN_ACTIVE,
    REQUEST_COOLDOWN_ACTIVE,
    REQUESTER_QUOTA_EXHAUSTED,
    CONCURRENT_DUPLICATE,
    COALESCED,
    OUT_OF_REVIEW_SCOPE,
    BOT_AUTHOR,
    BOT_REVIEWER,
    STALE_ROLLOUT_REVISION,
    WORKSPACE_INACTIVE,
    PRACTICES_DISABLED,
    NO_ACTIVE_PRACTICE,
    REVIEW_MODEL_UNBOUND,
    /** Only an answer to the person who asks: they chose No AI, or a tier that no ready model is within. */
    MEMBER_AI_DECLINED,
    /** Only an answer to the person who asks: the review needs their choice, and they have not chosen yet. */
    MEMBER_AI_NOT_CHOSEN,
    /**
     * Only an answer to the person who asks: they have no standing link to an account in a tool that the workspace uses. It says nothing about
     * their AI choice, and it is the answer for each choice.
     */
    REQUESTER_UNLINKED,
    PERSON_DATA_ERASED,
    FEEDBACK_MODE_OFF,
    SUBJECT_UNLINKED,
    MERGE_ACTOR_UNAVAILABLE,
    MODEL_UNAVAILABLE,
    BUDGET_EXHAUSTED,
    ITEM_NOT_VISIBLE,
    VERSION_SUPERSEDED,
    PENDING_DEADLINE_EXCEEDED,
    ITEM_GONE,
    ITEM_CLOSED,
    /**
     * History only: a released review signal keyed by the pull request head; it names no review to resume. No code
     * writes it, and old rows keep it.
     */
    LEGACY_REVIEW_UNBOUND,
    /** The occasion kept no usable record of the work as it was; the current work is never reviewed in its place. */
    OCCASION_EVIDENCE_UNAVAILABLE,
    /**
     * The occasion kept its record, and the evidence that it pins is larger than a review holds. It says nothing about
     * the work. A newer version of the item opens a new occasion.
     */
    EVIDENCE_TOO_LARGE,
    /** Consent to read the work is inactive. The occasion can be offered again before its deadline. */
    CONSENT_WITHHELD,
    /**
     * A commit of the work names an author, a committer or a co-author who is no known user of the provider, so nobody
     * can say whether that person allows a review. It says nothing about any person's choice. The occasion is offered
     * again before its deadline.
     */
    COMMIT_AUTHOR_UNKNOWN,
    /** Hephaestus could not read the commits of the work. The occasion is offered again before its deadline. */
    COMMITS_UNREADABLE,
    /** The worker could not read the work on its last attempt. The pending request will retry. */
    SOURCE_UNAVAILABLE,
    /** The occasion waits in its item's quiet window, which a newer occasion of the item extends up to the cap. */
    QUIET_WINDOW,
    /**
     * A practice the window selects is still measured by an earlier review of the item, or an earlier event review of
     * the item has not started yet; the window waits for it.
     */
    REVIEW_IN_PROGRESS,
    /** Every practice the occasion selects already has a current result or is being measured. */
    ALREADY_CURRENT;
}
