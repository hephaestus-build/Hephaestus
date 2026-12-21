package de.tum.cit.aet.hephaestus.mentor.metrics;

import org.jspecify.annotations.Nullable;

/**
 * The closed list of the Mentor's counter series. Each constant is one series: a meter of {@link MentorMetrics} and,
 * where the meter has several series, a fixed label value. {@link MentorCounts} binds every constant, so each series
 * reads 0 from start.
 */
public enum MentorCount {
    /** An answer effect whose committed answer text was missing at the proof. Any count is a defect. */
    ANSWER_TEXT_MISSING(Meter.ANSWER_TEXT_MISSING, null, null),
    /** An account's or a team's review attempt, or a listing of them, failed and is tried again. */
    REVIEW_RUN_FAILED(Meter.REVIEW_PASS_FAILURES, "step", "run"),
    /** The listing or the run of a question outside a workspace failed and is tried again. */
    QUESTION_RUN_FAILED(Meter.REVIEW_PASS_FAILURES, "step", "question"),
    // What became of a question outside a workspace, once its attempt ended it.
    PERSONAL_QUESTION_ANSWERED(Meter.PERSONAL_QUESTION, "outcome", "ANSWERED"),
    PERSONAL_QUESTION_ANSWER_INVALID(Meter.PERSONAL_QUESTION, "outcome", "ANSWER_INVALID"),
    PERSONAL_QUESTION_NOT_ANSWERED(Meter.PERSONAL_QUESTION, "outcome", "NOT_ANSWERED"),
    // What became of a team post that its commit answered: the read's silences, and the call's two ends.
    TEAM_POST_WRITTEN(Meter.TEAM_POST, "outcome", "WRITTEN"),
    TEAM_POST_ANSWER_INVALID(Meter.TEAM_POST, "outcome", "ANSWER_INVALID"),
    TEAM_POST_NOTHING_TO_SAY(Meter.TEAM_POST, "outcome", "NOTHING_TO_SAY"),
    TEAM_POST_NOT_ENABLED(Meter.TEAM_POST, "outcome", "NOT_ENABLED"),
    TEAM_POST_TOO_LARGE(Meter.TEAM_POST, "outcome", "TOO_LARGE"),
    TEAM_POST_OUTPUT_LIMIT(Meter.TEAM_POST, "outcome", "OUTPUT_LIMIT"),
    // What became of a member's question in a team review's discussion, once its commit ended it.
    TEAM_QUESTION_ANSWERED(Meter.TEAM_QUESTION, "outcome", "ANSWERED"),
    TEAM_QUESTION_CANNOT_SAY(Meter.TEAM_QUESTION, "outcome", "CANNOT_SAY"),
    TEAM_QUESTION_ANSWER_INVALID(Meter.TEAM_QUESTION, "outcome", "ANSWER_INVALID"),
    // A due revisit that a team post refused, by its reason.
    REVISIT_REFUSED_MALFORMED(Meter.REVISIT_REFUSED, "reason", "MALFORMED"),
    REVISIT_REFUSED_NO_CITATION(Meter.REVISIT_REFUSED, "reason", "NO_CITATION"),
    REVISIT_REFUSED_UNKNOWN_CITATION(Meter.REVISIT_REFUSED, "reason", "UNKNOWN_CITATION"),
    REVISIT_REFUSED_MEMBER_NAME(Meter.REVISIT_REFUSED, "reason", "MEMBER_NAME"),
    REVISIT_REFUSED_GRADE_WORD(Meter.REVISIT_REFUSED, "reason", "GRADE_WORD"),
    REVISIT_REFUSED_MISSING(Meter.REVISIT_REFUSED, "reason", "MISSING"),
    REVISIT_REFUSED_LEFT_OUT(Meter.REVISIT_REFUSED, "reason", "LEFT_OUT"),
    REVISIT_REFUSED_UNEARNED_CONCLUSION(Meter.REVISIT_REFUSED, "reason", "UNEARNED_CONCLUSION"),

    // A team post's reply that its check refused, by reason. NO_CALL: the model answered without the tool. MISSING,
    // LEFT_OUT and UNEARNED_CONCLUSION refuse one revisit only, never a whole reply.
    TEAM_REPLY_REFUSED_MALFORMED(Meter.TEAM_REPLY_REFUSED, "reason", "MALFORMED"),
    TEAM_REPLY_REFUSED_NO_CITATION(Meter.TEAM_REPLY_REFUSED, "reason", "NO_CITATION"),
    TEAM_REPLY_REFUSED_UNKNOWN_CITATION(Meter.TEAM_REPLY_REFUSED, "reason", "UNKNOWN_CITATION"),
    TEAM_REPLY_REFUSED_MEMBER_NAME(Meter.TEAM_REPLY_REFUSED, "reason", "MEMBER_NAME"),
    TEAM_REPLY_REFUSED_GRADE_WORD(Meter.TEAM_REPLY_REFUSED, "reason", "GRADE_WORD"),
    TEAM_REPLY_REFUSED_NO_CALL(Meter.TEAM_REPLY_REFUSED, "reason", "NO_CALL"),
    // A guidance entry of a posted team reply that its check left out, by reason. The post went on without it.
    TEAM_GUIDANCE_INVALID_SHAPE(Meter.TEAM_GUIDANCE_INVALID, "reason", "SHAPE"),
    TEAM_GUIDANCE_INVALID_UNKNOWN_VALUE(Meter.TEAM_GUIDANCE_INVALID, "reason", "UNKNOWN_VALUE"),
    TEAM_GUIDANCE_INVALID_NOT_ASSESSED(Meter.TEAM_GUIDANCE_INVALID, "reason", "NOT_ASSESSED"),
    TEAM_GUIDANCE_INVALID_DUPLICATE(Meter.TEAM_GUIDANCE_INVALID, "reason", "DUPLICATE"),
    TEAM_GUIDANCE_INVALID_TEXT(Meter.TEAM_GUIDANCE_INVALID, "reason", "TEXT"),
    TEAM_GUIDANCE_INVALID_SOURCES(Meter.TEAM_GUIDANCE_INVALID, "reason", "SOURCES"),
    TEAM_GUIDANCE_INVALID_UNEARNED(Meter.TEAM_GUIDANCE_INVALID, "reason", "UNEARNED"),
    TEAM_GUIDANCE_INVALID_NOTHING_TO_RETIRE(Meter.TEAM_GUIDANCE_INVALID, "reason", "NOTHING_TO_RETIRE"),
    // A choice of a posted team reply that its check dropped, by reason. The post went on without it.
    TEAM_CHOICE_DROPPED_MALFORMED(Meter.TEAM_CHOICE_DROPPED, "reason", "MALFORMED"),
    TEAM_CHOICE_DROPPED_NO_CITATION(Meter.TEAM_CHOICE_DROPPED, "reason", "NO_CITATION"),
    TEAM_CHOICE_DROPPED_UNKNOWN_CITATION(Meter.TEAM_CHOICE_DROPPED, "reason", "UNKNOWN_CITATION"),
    TEAM_CHOICE_DROPPED_MEMBER_NAME(Meter.TEAM_CHOICE_DROPPED, "reason", "MEMBER_NAME"),
    TEAM_CHOICE_DROPPED_GRADE_WORD(Meter.TEAM_CHOICE_DROPPED, "reason", "GRADE_WORD"),
    // A posted team reply that offered no choice although the packet named problems that leave the team one.
    TEAM_CHOICE_DECLINED(Meter.TEAM_CHOICE_DECLINED, null, null),
    // A review call that the model gateway refused, for any owner, by what the attempt ended with.
    REVIEW_CALL_REFUSED_PASSING(Meter.REVIEW_CALL_REFUSED, "refusal", "passing"),
    REVIEW_CALL_REFUSED_CONSENT_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "consent_changed"),
    REVIEW_CALL_REFUSED_AUTHORIZATION_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "authorization_changed"),
    REVIEW_CALL_REFUSED_REVIEW_UNAVAILABLE(Meter.REVIEW_CALL_REFUSED, "refusal", "review_unavailable"),
    REVIEW_CALL_REFUSED_NOT_ADMITTED(Meter.REVIEW_CALL_REFUSED, "refusal", "not_admitted"),
    REVIEW_CALL_REFUSED_LIMITS_CHANGED(Meter.REVIEW_CALL_REFUSED, "refusal", "limits_changed"),
    REVIEW_CALL_REFUSED_STALE_ATTEMPT(Meter.REVIEW_CALL_REFUSED, "refusal", "stale_attempt"),
    REVIEW_CALL_REFUSED_PROVIDER_REFUSED(Meter.REVIEW_CALL_REFUSED, "refusal", "provider_refused"),
    REVIEW_CALL_REFUSED_PAGE_LIMIT_REACHED(Meter.REVIEW_CALL_REFUSED, "refusal", "page_limit_reached"),
    REVIEW_CALL_REFUSED_PAGE_TIMED_OUT(Meter.REVIEW_CALL_REFUSED, "refusal", "page_timed_out"),
    REVIEW_CALL_REFUSED_PAGE_NO_CAPACITY(Meter.REVIEW_CALL_REFUSED, "refusal", "page_no_capacity"),
    REVIEW_CALL_REFUSED_PAGE_TOO_LONG(Meter.REVIEW_CALL_REFUSED, "refusal", "page_too_long"),
    REVIEW_CALL_REFUSED_PAGE_ANSWER_INVALID(Meter.REVIEW_CALL_REFUSED, "refusal", "page_answer_invalid"),
    REVIEW_CALL_REFUSED_PAGE_PROVIDER_REFUSED(Meter.REVIEW_CALL_REFUSED, "refusal", "page_provider_refused"),
    REVIEW_CALL_REFUSED_PAGE_PROVIDER_UNAVAILABLE(Meter.REVIEW_CALL_REFUSED, "refusal", "page_provider_unavailable"),
    // A request that failed because the AI provider was unavailable for its last claim, by whose mentor answered it.
    PROVIDER_UNAVAILABLE_PERSON(Meter.PROVIDER_UNAVAILABLE, "owner", "person"),
    PROVIDER_UNAVAILABLE_WORK_PLACE(Meter.PROVIDER_UNAVAILABLE, "owner", "work_place"),
    PROVIDER_UNAVAILABLE_TEAM(Meter.PROVIDER_UNAVAILABLE, "owner", "team");

    /** The meters that the constants count on. {@link MentorCounts} maps each to its catalog name. */
    enum Meter {
        ANSWER_TEXT_MISSING,
        REVIEW_PASS_FAILURES,
        PERSONAL_QUESTION,
        TEAM_POST,
        TEAM_QUESTION,
        REVISIT_REFUSED,
        TEAM_REPLY_REFUSED,
        TEAM_GUIDANCE_INVALID,
        TEAM_CHOICE_DROPPED,
        TEAM_CHOICE_DECLINED,
        REVIEW_CALL_REFUSED,
        PROVIDER_UNAVAILABLE
    }

    private final Meter meter;
    private final @Nullable String label;
    private final @Nullable String value;

    MentorCount(Meter meter, @Nullable String label, @Nullable String value) {
        this.meter = meter;
        this.label = label;
        this.value = value;
    }

    Meter meter() {
        return meter;
    }

    @Nullable
    String label() {
        return label;
    }

    @Nullable
    String value() {
        return value;
    }
}
