package de.tum.cit.aet.hephaestus.platform.metrics;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;

/**
 * Each reason for ending work has one conclusion and one catalog key. A reason explains an operation,
 * never the quality of someone's work. The caller must select the reason its reader may see before rendering it.
 */
public enum WorkReason {
    // Actions and runs
    COMPLETED(Conclusion.DONE),
    REJECTED(Conclusion.WITHHELD),
    RECIPIENT_UNAVAILABLE(Conclusion.WITHHELD),
    NOT_CONFIGURED(Conclusion.FAILED),
    WITHDRAWN(Conclusion.CANCELLED),
    SUPERSEDED(Conclusion.CANCELLED),
    SILENCED(Conclusion.WITHHELD),
    ATTEMPTS_EXHAUSTED(Conclusion.FAILED),
    EXPIRED(Conclusion.CANCELLED),
    RESTORE_HELD(Conclusion.CANCELLED),
    ABSENT(Conclusion.NOTHING_TO_DO),
    WRITE_UNCONFIRMED(Conclusion.UNKNOWN),
    LEASE_LOST_AFTER_WRITE(Conclusion.UNKNOWN),
    RESTORE_UNPROVEN(Conclusion.UNKNOWN),
    HANDED_OFF(Conclusion.DONE),
    FAILED(Conclusion.FAILED),
    CANCELLED(Conclusion.CANCELLED),
    NOT_STARTED(Conclusion.FAILED),
    DEADLINE(Conclusion.FAILED),
    AUTHORITY_CHANGED(Conclusion.WITHHELD),

    // Conversation turns
    START_WAIT_EXPIRED(Conclusion.FAILED),
    CONTEXT_ERASED(Conclusion.CANCELLED),
    TURN_FAILURE_UNSPECIFIED(Conclusion.FAILED),
    DEADLINE_PASSED(Conclusion.CANCELLED),
    TIMED_OUT(Conclusion.FAILED),
    PROVIDER_UNAVAILABLE(Conclusion.FAILED),

    // Reviews
    DRAIN_GRACEFUL(Conclusion.CANCELLED),
    DRAIN_IMMEDIATE(Conclusion.CANCELLED),
    BUDGET_EXHAUSTED(Conclusion.WITHHELD),
    MODEL_UNAVAILABLE(Conclusion.FAILED),
    MEMBER_AI_DECLINED(Conclusion.WITHHELD),
    PERSON_DATA_ERASED(Conclusion.CANCELLED),
    CANCELLED_BY_ADMIN(Conclusion.CANCELLED),
    EMERGENCY_STOP(Conclusion.CANCELLED),
    CANCELLED_BY_REQUESTER(Conclusion.CANCELLED),
    CONTRACT_CHANGED(Conclusion.CANCELLED),
    NO_SANDBOX_ROOM(Conclusion.FAILED),
    REPLACED(Conclusion.CANCELLED),
    BOARD_REVIEWS_OFF(Conclusion.WITHHELD),
    PRACTICES_DISABLED(Conclusion.WITHHELD),
    PERSON_ATTRIBUTION_UNKNOWN(Conclusion.WITHHELD),
    STALE_ROLLOUT_REVISION(Conclusion.CANCELLED),
    SOURCES_MOVED(Conclusion.CANCELLED),
    REVIEW_ENDED(Conclusion.NOTHING_TO_DO),
    EXECUTION_FAILED(Conclusion.FAILED),
    PREPARATION_FAILED(Conclusion.FAILED),
    PROCESSING_FAILED(Conclusion.FAILED),
    EXECUTION_INCOMPLETE(Conclusion.FAILED),
    WORKFLOW_FAILED(Conclusion.FAILED),
    EVIDENCE_NOT_READ(Conclusion.FAILED),
    LINKED_WORK_NOT_ACCESSIBLE(Conclusion.WITHHELD),
    CALL_UNKNOWN(Conclusion.FAILED),
    RESULT_WITHHELD(Conclusion.WITHHELD),
    READINESS_REFUSED(Conclusion.WITHHELD),
    BUDGET(Conclusion.WITHHELD),
    ENGINE_CHANGED(Conclusion.CANCELLED),
    COMPOSITION_UNCONFIRMED(Conclusion.UNKNOWN),
    EVIDENCE_TOO_LARGE(Conclusion.WITHHELD),
    NOT_RUN(Conclusion.FAILED),

    // Feedback and delivery
    VOLUME_CAPPED(Conclusion.WITHHELD),
    COMPOSER_WITHHELD(Conclusion.WITHHELD),
    NOTHING_NEW(Conclusion.NOTHING_TO_DO),
    REPEATS_DELIVERED_NOTE(Conclusion.NOTHING_TO_DO),
    REACTED_DISAGREE(Conclusion.WITHHELD),
    REACTED_NOT_APPLICABLE(Conclusion.WITHHELD),
    CONVERSATION_EXPIRED(Conclusion.CANCELLED),
    DELIVERY_UNCONFIRMED(Conclusion.UNKNOWN),
    ITEM_GONE(Conclusion.CANCELLED),
    ITEM_NOT_VISIBLE(Conclusion.WITHHELD),
    CONSENT_WITHHELD(Conclusion.WITHHELD),
    ITEM_CLOSED(Conclusion.CANCELLED),
    ITEM_MERGED(Conclusion.CANCELLED),
    ITEM_STATE_INELIGIBLE(Conclusion.WITHHELD),
    ISSUE_SNAPSHOT_CHANGED(Conclusion.CANCELLED),
    PUBLIC_SUBJECT_INELIGIBLE(Conclusion.WITHHELD),
    NO_AI(Conclusion.WITHHELD),
    DELIVERY_OFF(Conclusion.WITHHELD),
    PERSON_SUPPRESSED(Conclusion.WITHHELD),
    EMPTY_AFTER_SANITIZE(Conclusion.WITHHELD),
    INSTANCE_SILENCED(Conclusion.WITHHELD),
    FEEDBACK_OFF(Conclusion.WITHHELD),
    FEEDBACK_ON_REQUEST(Conclusion.WITHHELD),
    WORKSPACE_DISABLED(Conclusion.WITHHELD),
    WORKSPACE_DELIVERY_PAUSED(Conclusion.WITHHELD),
    OUTSIDE_CURRENT_SCOPE(Conclusion.WITHHELD),
    APPROVAL_STALE(Conclusion.CANCELLED),
    PRACTICE_REQUIRES_APPROVAL(Conclusion.WITHHELD),
    APPROVAL_RETIRED(Conclusion.WITHHELD),
    WORK_COPY_OFF(Conclusion.WITHHELD),
    BACKFILL_QUIET(Conclusion.WITHHELD),
    RESULT_MARKED_INCORRECT(Conclusion.WITHHELD),
    REVIEWED_VERSION_CHANGED(Conclusion.CANCELLED),
    WORK_CHANGED(Conclusion.CANCELLED),
    PRACTICE_CHANGED(Conclusion.CANCELLED),
    WORK_AND_PRACTICE_CHANGED(Conclusion.CANCELLED),
    SOURCE_BRANCH_MISSING(Conclusion.CANCELLED),
    REVIEW_CANCELLED(Conclusion.CANCELLED),
    EVIDENCE_NOT_PERMITTED(Conclusion.WITHHELD),
    NO_EVIDENCE(Conclusion.WITHHELD),
    UNCORROBORATED(Conclusion.WITHHELD),
    PUBLIC_HISTORY_CHANGED(Conclusion.CANCELLED),
    PUBLIC_DELIVERY_UNRESOLVED(Conclusion.UNKNOWN),
    STEP_LIMIT(Conclusion.FAILED),
    NOT_COMPOSED(Conclusion.FAILED),
    NOT_SENT_AGAIN(Conclusion.WITHHELD),
    LINEAGE_CLOSED(Conclusion.WITHHELD),
    WRITTEN_BY_ANOTHER_ACCOUNT(Conclusion.WITHHELD),
    PRACTICE_STOPPED(Conclusion.WITHHELD),
    HUMAN_CONTROLLED(Conclusion.WITHHELD),
    GONE(Conclusion.CANCELLED),
    UNSUPPORTED(Conclusion.WITHHELD),
    REPLIED(Conclusion.WITHHELD),
    NOT_PERMITTED(Conclusion.WITHHELD),
    THREAD_UNAVAILABLE(Conclusion.WITHHELD),
    THREAD_UNCONFIRMED(Conclusion.UNKNOWN),

    // Practice assignments
    ROLE_UNAVAILABLE(Conclusion.WITHHELD),
    BOT_AUTHOR(Conclusion.WITHHELD),
    BOT_REVIEWER(Conclusion.WITHHELD),
    OUTSIDE_REVIEW_SCOPE(Conclusion.WITHHELD),
    CHECKS_PENDING(Conclusion.WITHHELD),
    CHECKS_AWAITING_APPROVAL(Conclusion.WITHHELD),
    NO_CHECKS_REPORTED(Conclusion.WITHHELD),
    WORKSPACE_INACTIVE(Conclusion.WITHHELD),
    VERSION_UNAVAILABLE(Conclusion.WITHHELD),
    SOURCE_CONTRACT_UNSUPPORTED(Conclusion.WITHHELD),
    ITEM_CAPABILITY_UNSUPPORTED(Conclusion.WITHHELD),
    MODEL_PURPOSE_UNKNOWN(Conclusion.WITHHELD),
    COPY_AUTHORITY_UNAVAILABLE(Conclusion.FAILED),

    // Result admission
    MALFORMED_CANDIDATE(Conclusion.FAILED),
    OUTCOME_PROBLEM_MISMATCH(Conclusion.FAILED),
    WARRANT_OUTCOME_MISMATCH(Conclusion.FAILED),
    RESULT_CITATIONS_REQUIRED(Conclusion.FAILED),
    MET_COVERAGE_INCOMPLETE(Conclusion.FAILED),
    COVERAGE_INCONSISTENT(Conclusion.FAILED),
    EXAMPLE_OUTCOME_MISMATCH(Conclusion.FAILED),
    EXAMPLE_OVERLAPS_PROBLEM(Conclusion.FAILED),
    BASIS_CITATION_OUT_OF_RANGE(Conclusion.FAILED),
    DUPLICATE_PROBLEM_KEY(Conclusion.FAILED),
    BASIS_STATE_UNSUPPORTED(Conclusion.FAILED),
    BASIS_REVISION_UNSUPPORTED(Conclusion.FAILED),
    QUOTE_UNVERIFIED(Conclusion.FAILED),
    SOURCE_UNAVAILABLE(Conclusion.FAILED),
    BASIS_WITNESS_MISSING(Conclusion.FAILED),
    DUTY_QUOTE_UNVERIFIED(Conclusion.FAILED),
    CONSULTED_SOURCE_UNREAD(Conclusion.FAILED),
    ABSENCE_NOT_SEARCHED(Conclusion.FAILED),
    ABSENCE_HITS_UNEXPLAINED(Conclusion.FAILED),
    ABSENCE_UNBOUNDED(Conclusion.FAILED),
    UNDECLARED_SOURCE_CITED(Conclusion.FAILED),
    UNFINISHED_RUN_CITED(Conclusion.FAILED),
    CITATION_ELEMENT_UNRESOLVED(Conclusion.FAILED),
    MET_ON_INCOMPLETE_CAPTURE(Conclusion.FAILED),
    PROBLEM_UNCONFIRMED(Conclusion.FAILED);

    public enum Conclusion {
        DONE,
        NOTHING_TO_DO,
        WITHHELD,
        FAILED,
        CANCELLED,
        UNKNOWN
    }

    private final Conclusion conclusion;

    WorkReason(Conclusion conclusion) {
        this.conclusion = conclusion;
    }

    public Conclusion conclusion() {
        return conclusion;
    }

    public LabelDTO label() {
        return MentoringCopy.label(MentoringCopy.code("work.reason.", this));
    }
}
