package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Asks the attempt's owner for room for a call ({@link AttemptCallLimits}), and answers its refusal. */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class AttemptCallGuard {
    static final String ATTEMPT_WORK_SPENT = "This attempt has reached its limit for model calls.";

    private final AttemptCallOwners owners;

    /**
     * @throws ResponseStatusException when the attempt's work has no room for the call
     */
    void check(ProxyRouting route) {
        var attempt = route.ownedAttempt();
        var limits = attempt == null ? null : owners.limits(attempt.source());
        if (attempt == null || limits == null) return;
        try {
            limits.check(attempt);
        } catch (AttemptCallLimits.Refused refused) {
            var status = refused.reason() == Reason.BUDGET ? HttpStatus.PAYMENT_REQUIRED : HttpStatus.FORBIDDEN;
            throw new ResponseStatusException(status, refusal(refused.reason()), refused);
        }
    }

    private static String refusal(Reason reason) {
        return switch (reason) {
            case BUDGET -> "The review is no longer available for this call.";
            case WORK_SPENT -> ATTEMPT_WORK_SPENT;
        };
    }
}
