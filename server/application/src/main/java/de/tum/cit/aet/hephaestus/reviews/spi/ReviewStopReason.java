package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;

@OpenWireCode
public enum ReviewStopReason {
    TIMED_OUT,
    EXECUTION_FAILED,
    PREPARATION_FAILED,
    PROCESSING_FAILED,
    PERSON_DATA_ERASED,
    STALE_ROLLOUT_REVISION,
    CANCELLED_BY_ADMIN,
    REPLACED,
    /** History only: the review was cancelled before stop reasons were recorded. Old rows keep it; no code writes it. */
    LEGACY_FAILURE,
    EXECUTION_INCOMPLETE,
    RESULT_WITHHELD,
    READINESS_REFUSED,
    BUDGET,
    DEADLINE,
    CANCELLED,
    /**
     * An instance admin stopped the work of the whole instance while the review ran. Its results stay. It says nothing
     * about the work, and nothing carries the review or runs it again.
     */
    EMERGENCY_STOP,
    ENGINE_CHANGED,
    MODEL_UNAVAILABLE,
    /** History only: the review ran before its coverage was recorded. No code writes it, and old rows keep it. */
    LEGACY_SCOPE_UNKNOWN,
    CONTRACT_CHANGED,
    NO_SANDBOX_ROOM,
    /** The results were admitted, but the attempts ended before they could confirm a decision for each destination. */
    COMPOSITION_UNCONFIRMED,
    /**
     * The model provider answered none of the review's calls, or limited their rate, until the review's bound passed. It
     * describes the provider, never the work.
     */
    PROVIDER_UNAVAILABLE,
    /**
     * The evidence exceeded a sandbox limit or a practice could not read the required evidence within its limits.
     * It describes the evidence's size, never the work.
     */
    EVIDENCE_TOO_LARGE,
    /**
     * A source that the practice reads changed before it started, and no newer review of the item measured it or can
     * still measure it. It is carried: the item's next readiness edge measures the practice again, or the next milestone
     * for a practice in feedback mode Off. {@link #REPLACED} names the case where a newer review measured it or can
     * still measure it.
     */
    SOURCES_MOVED,
    /**
     * The practice is owed and was never measured: the attempt ended before it started or finished, by its deadline, a
     * watchdog or a lost sandbox. It says nothing about the work. It is carried, and the run keeps its own stop reason.
     */
    NOT_RUN,
    /**
     * The review may no longer go on, so a boundary stopped it (ADR 0134). It describes neither the work nor the cause,
     * which can be private to one person. Its unmeasured practices are carried as {@link #NOT_RUN}.
     */
    AUTHORITY_CHANGED,
    /**
     * An admin turned practices off while the review ran. The work does not count as reviewed: its unmeasured practices
     * are carried as {@link #NOT_RUN}, so once practices are on again, its next occasion or a request measures them.
     */
    PRACTICES_DISABLED,
    /**
     * The review is of a board, and board reviews are off in the workspace. It names no person and no member's choice.
     * It is deliberate: nothing carries it or runs the review again.
     */
    BOARD_REVIEWS_OFF,
    /**
     * No owner attributes the kind of a source that the review reads, so nobody could prove that it holds no restricted
     * person's data, and no model read it. Nothing was erased, and it says nothing about the work.
     */
    PERSON_ATTRIBUTION_UNKNOWN,
    /** The workflow package gave no result for the practice: it does not start, it threw an error, or it ended without one. */
    WORKFLOW_FAILED,
    /** The last answer for the practice was refused because the review had not read a source that the practice needs. */
    EVIDENCE_NOT_READ,
    /** The practice needs an issue of another repository that the review did not read. */
    LINKED_WORK_NOT_ACCESSIBLE,
    /** Two claims in turn lost the same step with a model call still unconfirmed. */
    CALL_UNKNOWN;
}
