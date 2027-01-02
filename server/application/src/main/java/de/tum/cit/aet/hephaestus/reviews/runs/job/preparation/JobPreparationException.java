package de.tum.cit.aet.hephaestus.reviews.runs.job.preparation;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/** Preparation failures are terminal unless a classified subtype such as {@link ReviewSourceNotReadyException} permits retry. */
@NamedInterface(name = "admission", propagate = false)
public class JobPreparationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** Source-owned diagnostics only: these reasons neither authorize a retry nor disclose exception text. */
    public enum Reason {
        UNCLASSIFIED,
        REVIEWED_WORK_UNAVAILABLE,
        SOURCE_AUTHORITY_UNAVAILABLE,
        /** A person whose work the source holds has not allowed its capture. */
        CONSENT_WITHHELD,
        REVIEW_RANGE_UNAVAILABLE,
        INPUT_CONTRACT_INVALID,
        REQUIRED_SOURCE_COLLECTION_FAILED,
        COPY_EXPIRED,
        /** A required source is larger than its capture limit. */
        REQUIRED_SOURCE_TOO_LARGE,
        WORKSPACE_RENDERING_FAILED,
    }

    private final Reason reason;

    public JobPreparationException(String message) {
        this(Reason.UNCLASSIFIED, message);
    }

    public JobPreparationException(String message, Throwable cause) {
        this(Reason.UNCLASSIFIED, message, cause);
    }

    public JobPreparationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public JobPreparationException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
