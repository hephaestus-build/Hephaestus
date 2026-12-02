package de.tum.cit.aet.hephaestus.agent.job;

public enum ReviewJobCancellationReason {
    DRAIN_GRACEFUL,
    DRAIN_IMMEDIATE,
    BUDGET_EXHAUSTED,
    MODEL_UNAVAILABLE,
    MEMBER_AI_DECLINED,
    PERSON_DATA_ERASED,
    CANCELLED_BY_ADMIN,
    CANCELLED_BY_REQUESTER,
    CONTRACT_CHANGED,
    /** The sandbox runtime had no room for the review in time, or the sandbox quota can never hold its sandbox. */
    NO_SANDBOX_ROOM,
    /** A newer occasion of the item waits at another version, so the review stopped before it started. */
    REPLACED,
    /** The job's review is team work, and no team AI rule lets a model read it. */
    TEAM_AI_NOT_PERMITTED,
    /** The sources of every practice of the review moved while it waited, and no newer review takes each one over. */
    SOURCES_MOVED,
    /** The workspace's review settings changed while the review waited. */
    STALE_ROLLOUT_REVISION,
    /** The job's review was cancelled or ended before the job ran, for a reason that the review records. */
    REVIEW_ENDED
}
