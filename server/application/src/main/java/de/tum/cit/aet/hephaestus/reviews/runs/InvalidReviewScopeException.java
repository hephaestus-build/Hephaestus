package de.tum.cit.aet.hephaestus.reviews.runs;

import java.io.Serial;

public class InvalidReviewScopeException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public InvalidReviewScopeException(String message) {
        super(message);
    }

    InvalidReviewScopeException(String message, Throwable cause) {
        super(message, cause);
    }
}
