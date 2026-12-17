package de.tum.cit.aet.hephaestus.integration.core.itemevent;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose work Hephaestus cannot read: a {@code work-unreadable} problem whose label code names the
 * capture code. The answer says only that Hephaestus cannot read the work now and why, never what the work is or who
 * made it. A lasting condition answers 422. A condition that another attempt can pass answers 503 with a
 * {@code Retry-After} of {@code hephaestus.item-event-ledger.pending-retry-after}: the wait after which Hephaestus
 * itself offers the same work again for a review.
 *
 * <p>Lives in integration, as the core advice must not depend on integration types. One step above
 * {@code GlobalControllerAdvice}, whose catch-all would otherwise answer 500 first.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@RequiredArgsConstructor
public class ItemCaptureProblemAdvice {
    private static final Logger log = LoggerFactory.getLogger(ItemCaptureProblemAdvice.class);

    private final ItemEventLedgerProperties ledger;

    @ExceptionHandler(ItemCaptureException.class)
    public ResponseEntity<ProblemDetail> handle(ItemCaptureException capture) {
        var code = capture.code();
        var status = status(code);
        // The message can name internal values, so only the code is logged. A failure that a retry can pass is the
        // server's, so an operator sees it.
        (status == HttpStatus.SERVICE_UNAVAILABLE ? log.atWarn() : log.atInfo())
                .addKeyValue("event.name", "request.work_unreadable")
                .addKeyValue("capture.code", code.name())
                .log("Refused a request whose work could not be read");
        var label = MentoringCopy.label(MentoringCopy.code("work-unreadable.", shown(code)));
        var problem = ProblemType.WORK_UNREADABLE.labelledProblem(status, "Work unreadable", label);
        var answer = ResponseEntity.status(status);
        if (status == HttpStatus.SERVICE_UNAVAILABLE)
            answer.header(
                    HttpHeaders.RETRY_AFTER,
                    Long.toString(Math.max(1, ledger.pendingRetryAfter().toSeconds())));
        return answer.body(problem);
    }

    private static HttpStatus status(ItemCaptureCode code) {
        return switch (code) {
            case ITEM_REMOVED,
                    ITEM_NOT_VISIBLE,
                    VERSION_UNAVAILABLE,
                    CONSENT_WITHHELD,
                    SOURCE_TOO_LARGE,
                    OCCASION_EVIDENCE_UNAVAILABLE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case SOURCE_NOT_READY, CAPTURE_FAILED, CHECKOUT_UNVERIFIED -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    /**
     * What a person set for themselves is private (ADR 0125 decision 1): staff read a consent that is not in place as a
     * role that no eligible person holds ({@code ReviewWithholdings.shownToStaff}). So it reads here as work that
     * Hephaestus may not read, as a lost connection or permission does.
     */
    public static ItemCaptureCode shown(ItemCaptureCode code) {
        return code == ItemCaptureCode.CONSENT_WITHHELD ? ItemCaptureCode.ITEM_NOT_VISIBLE : code;
    }
}
