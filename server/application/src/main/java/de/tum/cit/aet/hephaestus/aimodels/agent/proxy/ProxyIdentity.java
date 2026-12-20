package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import de.tum.cit.aet.hephaestus.agentruns.proxy.GatewayCaller;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import org.jspecify.annotations.Nullable;

/**
 * A verified model-gateway caller. Its token or sandbox run names its attempt. Only this package creates one, after its
 * filters checked the credential: the authorization trusts any principal of this type.
 */
final class ProxyIdentity extends GatewayCaller {
    private final ProxyAttempt attempt;

    private ProxyIdentity(ProxyAttempt attempt) {
        this.attempt = attempt;
    }

    ProxyAttempt attempt() {
        return attempt;
    }

    @Override
    @Nullable
    public ProxyAttempt job() {
        return attempt.caller() == ProxyAttempt.Caller.REVIEW ? attempt : null;
    }

    @Nullable
    ProxyAttempt turn() {
        return attempt.caller() == ProxyAttempt.Caller.TURN ? attempt : null;
    }

    @Nullable
    ProxyAttempt draft() {
        return attempt.caller() == ProxyAttempt.Caller.DRAFT_REPORT ? attempt : null;
    }

    static ProxyIdentity of(AttemptJwt token) {
        return of(ProxyAttempt.of(token));
    }

    static ProxyIdentity of(ProxyAttempt attempt) {
        return new ProxyIdentity(attempt);
    }

    /** Names the caller for logs and rate limits, never with its credential. */
    String description() {
        return switch (attempt.caller()) {
            case REVIEW -> "job:" + attempt.id();
            case TURN -> "conversation-turn:" + attempt.id();
            case DRAFT_REPORT -> "report-draft:" + attempt.runId();
        };
    }

    @Override
    public String toString() {
        return description();
    }
}
