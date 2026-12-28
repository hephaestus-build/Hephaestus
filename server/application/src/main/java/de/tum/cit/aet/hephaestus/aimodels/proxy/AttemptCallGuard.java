package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits.Reason;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Asks the attempt's owner for room for a call ({@link AttemptCallLimits}), and answers its refusal. */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class AttemptCallGuard {
    static final String ATTEMPT_WORK_SPENT =
            "This review attempt has used the most model work that its practices may take; it makes no more model calls.";
    static final String PRACTICE_WITHOUT_MODEL =
            "This practice names no model purpose, so its review makes no model calls.";

    private final AttemptCallOwners owners;
    private final ObjectMapper mapper;

    /**
     * @param practiceId the practice that the call names, or null
     * @return what the call holds until it ends; empty for a call that no owner limits
     * @throws ResponseStatusException when the attempt's work has no room for the call
     */
    Optional<AttemptCallLimits.Hold> acquire(ProxyRouting route, byte[] body, @Nullable Long practiceId) {
        var attempt = route.ownedAttempt();
        var limits = attempt == null ? null : owners.limits(attempt.source());
        if (attempt == null || limits == null) return Optional.empty();
        var deadline = Objects.requireNonNull(route.workDeadline(), "a limited call has a work deadline");
        var call = new AttemptCallLimits.Call(
                body.length, deadline, practiceId, admission -> costBound(route, body, admission));
        try {
            return Optional.of(limits.hold(attempt, call));
        } catch (AttemptCallLimits.Refused refused) {
            var status = refused.reason() == Reason.BUDGET ? HttpStatus.PAYMENT_REQUIRED : HttpStatus.FORBIDDEN;
            throw new ResponseStatusException(status, refusal(refused.reason()), refused);
        }
    }

    private static String refusal(Reason reason) {
        return switch (reason) {
            case BUDGET -> "The scan budget or its frozen execution bounds do not permit this call.";
            case WORK_SPENT -> ATTEMPT_WORK_SPENT;
            case WORK_TIME -> LlmProxyService.WORK_TIME_OVER;
            case NO_MODEL -> PRACTICE_WITHOUT_MODEL;
        };
    }

    /** The bound that the call's ledger row holds while the call is open or unmeasured. */
    private BigDecimal costBound(ProxyRouting route, byte[] body, JsonNode admission) {
        var model = ConfigSnapshot.fromJson(admission, mapper).model();
        if (model == null || model.priceSnapshot() == null) throw unbounded(null);
        var request = mapper.readTree(body);
        if (!ProxyRequestBody.hasTextOnlyInput(request)) throw unbounded(null);
        Long output;
        try {
            output = OutputLimit.bound(model.apiProtocol(), route.outputLimit(), request);
        } catch (OutputLimit.Refused refused) {
            throw unbounded(refused);
        }
        var bound = ProxyCallLedger.costBound(model.priceSnapshot(), new ProxyCallLedger.Bound(body.length, output));
        if (bound == null) throw unbounded(null);
        return bound;
    }

    private static AttemptCallLimits.Refused unbounded(@Nullable Throwable cause) {
        return new AttemptCallLimits.Refused(Reason.BUDGET, cause);
    }
}
