package de.tum.cit.aet.hephaestus.reviews.agent.scan;

import java.io.Serial;

/**
 * No owner attributes the kind of a source that the scan selected next, so no model may read it. Nothing was erased:
 * the scan closes with its own reason, not as an unavailable model.
 */
public class ScanAttributionUnknownException extends ScanModelUnavailableException {
    @Serial
    private static final long serialVersionUID = 1L;

    public ScanAttributionUnknownException(Throwable cause) {
        super("No owner attributes the kind of a selected source", cause);
    }
}
