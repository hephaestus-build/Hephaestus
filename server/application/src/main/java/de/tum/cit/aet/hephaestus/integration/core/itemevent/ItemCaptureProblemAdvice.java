package de.tum.cit.aet.hephaestus.integration.core.itemevent;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.integration.core.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose work Hephaestus cannot read: a {@code work-unreadable} problem whose label code names the
 * capture code. The answer says only that Hephaestus cannot read the work now and why, never what the work is or who
 * made it. A lasting condition answers 422. A condition that another attempt can pass answers 503 with no
 * {@code Retry-After}: the request captures the work again at once, and what clears the condition (a provider that
 * finishes its ingest, credentials that an admin restores, a copy that this server can rebuild) gives no time. The item
 * event ledger's {@code pending-retry-after} paces its own re-offer of event reviews, not a client's request. An invalid
 * record that Hephaestus stored itself answers 500: only an operator's repair helps, so it logs an error and counts on
 * {@code practice.review.refused}.
 *
 * <p>Lives in integration, as the core advice must not depend on integration types. One step above
 * {@code GlobalControllerAdvice}, whose catch-all would otherwise answer 500 first.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@RequiredArgsConstructor
public class ItemCaptureProblemAdvice {
    private static final Logger log = LoggerFactory.getLogger(ItemCaptureProblemAdvice.class);

    private final MeterRegistry meters;

    @ExceptionHandler(ItemCaptureException.class)
    public ResponseEntity<ProblemDetail> handle(ItemCaptureException capture) {
        var code = capture.code();
        var status = status(code);
        // The answer never carries the message. A failure that another attempt can pass is the server's, so its log
        // line keeps the exception and its cause chain, as the catch-all logged it before: the cause names what failed.
        // An invalid stored record logs its message, which names the record by its id, and never its cause, whose
        // message can quote the record.
        Throwable cause = capture.getCause();
        var line = status == HttpStatus.SERVICE_UNAVAILABLE
                ? log.atWarn().setCause(capture)
                : code == ItemCaptureCode.STORED_RECORD_INVALID
                        ? log.atError()
                                .addKeyValue("error.message", capture.getMessage())
                                .addKeyValue(
                                        "exception.cause.type",
                                        cause == null
                                                ? "none"
                                                : cause.getClass().getName())
                        : log.atInfo();
        line.addKeyValue("event.name", "request.work_unreadable")
                .addKeyValue("capture.code", code.name())
                .log("Refused a request whose work could not be read");
        if (code == ItemCaptureCode.STORED_RECORD_INVALID)
            ReviewRefusalRecorder.record(meters, "submission", code.name());
        var label = MentoringCopy.label(MentoringCopy.code("work-unreadable.", shown(code)));
        var problem = ProblemType.WORK_UNREADABLE.labelledProblem(status, "Work unreadable", label);
        return ResponseEntity.status(status).body(problem);
    }

    private static HttpStatus status(ItemCaptureCode code) {
        return switch (code) {
            case ITEM_REMOVED,
                    ITEM_NOT_VISIBLE,
                    VERSION_UNAVAILABLE,
                    CONSENT_WITHHELD,
                    SOURCE_TOO_LARGE,
                    UNREADABLE_FILE_KIND,
                    OCCASION_EVIDENCE_UNAVAILABLE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case SOURCE_NOT_READY, CAPTURE_FAILED, CHECKOUT_UNVERIFIED -> HttpStatus.SERVICE_UNAVAILABLE;
            case STORED_RECORD_INVALID -> HttpStatus.INTERNAL_SERVER_ERROR;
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
