package de.tum.cit.aet.hephaestus.platform.web.errors;

import java.time.Instant;

/** Carries the next possible attempt to the caller that can schedule it. */
public class DeferredUntilException extends RuntimeException implements TransientFailure {
    private static final long serialVersionUID = 1L;
    private final Instant until;

    public DeferredUntilException(Instant until) {
        super("Provider throttled until " + until);
        this.until = until;
    }

    public Instant until() {
        return until;
    }
}
