package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import java.util.Locale;

/** The rule that refused the call, sent in {@link LlmProxyService#REFUSAL_HEADER}. */
public enum ProxyRefusal {
    /** The workspace's AI choice no longer permits the model. */
    AI_CHOICE,
    /** The budget that funds the call does not permit it. */
    BUDGET,
    /** The practice of the step has reached the gateway limit for calls or tokens. */
    PRACTICE_BUDGET,
    /** The step or its practice does not match the work of the attempt. */
    STEP_REFUSED,
    /**
     * A mentor's call fits the budget's measured spend, but not the upper bounds of the workspace's calls still open:
     * ask again once they end.
     */
    BUDGET_HELD,
    /** The instance or reporter reached the daily draft limit. */
    DRAFT_QUOTA,
    /** The attempt's work deadline has passed. */
    WORK_TIME,
    /** The attempt was ended while the call waited. */
    ATTEMPT_ENDED,
    /** The workspace's authority narrowed after the work was requested, so its run ended before the call (ADR 0134). */
    AUTHORITY_CHANGED,
    /**
     * No team AI rule lets a model read this team review ({@code TeamAiReviewCheck}).
     * The attempt may send and admit nothing more, so the proxy reports an ended attempt.
     */
    TEAM_AI_NOT_PERMITTED,
    /**
     * The inputs that the call reads may no longer be used, and another attempt can capture them again. The attempt ended,
     * so its caller hears what an ended attempt hears.
     */
    INPUTS_OUTDATED,
    /** The inputs that the call reads may no longer be used, and its work captures nothing again. */
    INPUTS_GONE,
    /** The endpoint could not grant capacity before the attempt ended. */
    CAPACITY,
    /** The attempt already had its most model calls in flight, or the gateway its most request bodies: ask again. */
    CALLS_IN_FLIGHT,
    /** A compose run's request holds a part that the server did not issue or serve to its claim. */
    NOT_COMPOSER_REQUEST,
    /** Another transaction holds what the owner of the call must read or lock before the send, such as an erasure: ask again. */
    CONTEXT_BUSY,
    /** A sandbox's chat call does not stream, so the proxy could not tell a long generation from a stalled one. */
    NOT_STREAMED,
    /**
     * The dispatch grant refused a person's own call: the account, their AI choice, the operator's model or a personal
     * cap. {@code llm_personal_grants_total} names the reason.
     */
    PERSONAL_NOT_GRANTED;

    static ModelCallFailure failure(String rule, int status) {
        return new ModelCallFailure("refused_" + rule.toLowerCase(Locale.ROOT), status);
    }
}
