package de.tum.cit.aet.hephaestus.ai.usage;

public enum UsageSourceType {
    REVIEW_JOB,
    CONVERSATION_TURN,
    /**
     * The decision, embedding and reranking calls of one review attempt's practice scripts; the source is the job.
     * Nothing writes these rows any more. Erasure, repricing and the person-data export still read the past ones.
     */
    PRACTICE_SCRIPT_DECISION,
    PRACTICE_SCRIPT_EMBEDDING,
    PRACTICE_SCRIPT_RERANKING,
    /** Synthetic capability checks; source_id groups the baseline and forced-choice calls, without a run. */
    PROBE,
    /**
     * A model call of a personal conversation with no workspace: the source is the personal attempt, and the personal
     * purse of the instance pays. No producer writes these rows yet.
     */
    PERSONAL_CONVERSATION,
    /**
     * A model call of a mentor attempt: the source is the attempt and its source attempt is the lease epoch. Its route
     * is a workspace's. No call is admitted yet.
     */
    MENTOR_ATTEMPT;
}
