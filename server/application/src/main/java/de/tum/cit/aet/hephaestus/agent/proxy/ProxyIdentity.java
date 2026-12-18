package de.tum.cit.aet.hephaestus.agent.proxy;

import de.tum.cit.aet.hephaestus.agent.attempt.AttemptJwt;
import org.jspecify.annotations.Nullable;

/**
 * A verified model-gateway caller. Its token or sandbox run names its attempt. Agent Runs owns it with {@link ProxyAttempt}:
 * the gateway's filters create it, and each owner's sandbox route reads the attempt from it.
 */
public record ProxyIdentity(ProxyAttempt attempt) {
    @Nullable
    public ProxyAttempt job() {
        return attempt.caller() == ProxyAttempt.Caller.REVIEW ? attempt : null;
    }

    @Nullable
    public ProxyAttempt turn() {
        return attempt.caller() == ProxyAttempt.Caller.TURN ? attempt : null;
    }

    @Nullable
    public ProxyAttempt draft() {
        return attempt.caller() == ProxyAttempt.Caller.DRAFT_REPORT ? attempt : null;
    }

    public static ProxyIdentity of(AttemptJwt token) {
        return of(ProxyAttempt.of(token));
    }

    public static ProxyIdentity of(ProxyAttempt attempt) {
        return new ProxyIdentity(attempt);
    }

    /** Names the caller for logs and rate limits, never with its credential. */
    public String description() {
        return switch (attempt.caller()) {
            case REVIEW -> "job:" + attempt.id();
            case TURN -> "conversation-turn:" + attempt.id();
            case DRAFT_REPORT -> "report-draft:" + attempt.runId();
        };
    }
}
