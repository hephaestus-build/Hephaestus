package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The proxy's own answers to a call that it does not send, and the rules behind them. */
@RequiredArgsConstructor
class ProxyRefusals {
    private static final Logger log = LoggerFactory.getLogger(ProxyRefusals.class);

    static final String AI_CHOICE_REFUSED = "Your AI choice no longer permits this model in this workspace.";

    private static final String INPUTS_GONE = "The inputs of this review can no longer be used.";

    private final ProxyAccounting accounting;
    private final ProxyRequestPolicy requestPolicy;
    private final ProxyRoutingService routingService;

    /**
     * The policy's refusal, or null if the call may proceed. If the board review switch stops the work, report an ended
     * attempt. Each runner then stops and stages nothing more. {@code pi-model-failure.ts} reads this text.
     * No member made this choice, so the text must not attribute it to a member.
     * If the inputs of a review have to be captured again, the answer is the same, and only the refusal's name differs.
     */
    @Nullable
    ResponseEntity<String> policy(ProxyRouting routing) {
        ProxyRefusal refused = requestPolicy.refusal(routing);
        if (refused == null) return null;
        if (refused == ProxyRefusal.BOARD_REVIEWS_OFF) {
            log.warn(
                    "Refused a model call of a board review because board reviews are off: principal={}",
                    routing.principalDescription());
            requestPolicy.sharedWorkRefused(routing);
            return of(HttpStatus.CONFLICT, refused, ProxyAttempt.ATTEMPT_ENDED);
        }
        if (refused == ProxyRefusal.INPUTS_OUTDATED) {
            requestPolicy.inputsOutdated(routing);
            return of(HttpStatus.CONFLICT, refused, ProxyAttempt.ATTEMPT_ENDED);
        }
        if (refused == ProxyRefusal.INPUTS_GONE) return of(HttpStatus.GONE, refused, INPUTS_GONE);
        return of(HttpStatus.FORBIDDEN, refused, AI_CHOICE_REFUSED);
    }

    /** Why the call may not be sent after its waits. None for a source whose fence decides that at the send. */
    @Nullable
    ResponseEntity<String> atDispatch(ProxyRouting routing) {
        return routingService.decidesAtSend(routing) ? null : now(routing);
    }

    /** Each rule of the call, and then the authorization recheck. An ended attempt's text stops every runner. */
    @Nullable
    ResponseEntity<String> now(ProxyRouting routing) {
        ResponseEntity<String> refused = policy(routing);
        if (refused != null) return refused;
        ProxyRefusal narrowed = routingService.dispatchRefusal(routing);
        return narrowed == null ? null : of(HttpStatus.CONFLICT, narrowed, ProxyAttempt.ATTEMPT_ENDED);
    }

    ResponseEntity<String> fenceCheckFailed(ProxyRouting routing, Throwable failure) {
        log.warn(
                "The check before a model request failed for principal {}: reason={}",
                routing.principalDescription(),
                failure.getClass().getSimpleName());
        return ResponseEntity.status(502).body("The server could not check whether this call may go.");
    }

    /** 503, so the runtime asks again while the attempt still runs. */
    ResponseEntity<String> busy() {
        accounting.refused(ProxyRefusal.CONTEXT_BUSY);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .header(LlmProxyService.REFUSAL_HEADER, ProxyRefusal.CONTEXT_BUSY.name())
                .body("The server cannot decide yet whether this call may go. Ask again.");
    }

    /** The proxy's own refusal, before the call reaches a provider. */
    ResponseEntity<String> of(HttpStatus status, ProxyRefusal rule, String message) {
        accounting.refused(rule);
        return ResponseEntity.status(status)
                .header(LlmProxyService.REFUSAL_HEADER, rule.name())
                .body(message);
    }
}
