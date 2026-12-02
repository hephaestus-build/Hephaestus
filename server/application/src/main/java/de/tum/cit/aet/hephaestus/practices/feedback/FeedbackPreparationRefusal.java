package de.tum.cit.aet.hephaestus.practices.feedback;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A conflict that preparation names, so a caller can tell why its package was refused. */
class FeedbackPreparationRefusal extends ResponseStatusException {
    private static final long serialVersionUID = 1L;

    private final Reason reason;

    FeedbackPreparationRefusal(Reason reason, String detail) {
        super(HttpStatus.CONFLICT, detail);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }

    enum Reason {
        NOT_SEALED,
        RECIPIENT_UNAVAILABLE,
        OTHER_CONTENT,
        SUPERSEDED,
        NOT_PUBLISHABLE
    }
}
