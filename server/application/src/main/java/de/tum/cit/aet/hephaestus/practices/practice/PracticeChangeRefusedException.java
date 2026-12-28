package de.tum.cit.aet.hephaestus.practices.practice;

import java.io.Serial;
import java.util.Objects;

/** One practice of a change cannot be published or used, with a message for the admin. Nothing was written. */
public final class PracticeChangeRefusedException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** The practice exists already, and the save names no version that it is based on. */
        EXPECTED_VERSION_MISSING,
        NOTHING_CHANGED,
        EXPECTATION_MISSING,
        REASON_MISSING,
        REASON_INVALID,
        NOT_TESTED,
        NOT_PUBLISHED,
        /** A draft practice comes into use with its newest version only. */
        NOT_THE_NEWEST_DRAFT,
        MIXED_NOT_CONFIRMED,
        INCOMPATIBLE_WORKFLOW,
        /** Another practice in use has the same check of the same package, and a review runs each check once. */
        CHECK_IN_USE,
        /** This release cannot read the stored version, or it cannot check work with it any more. */
        CANNOT_RUN
    }

    private final Reason reason;
    private final String practiceSlug;

    public PracticeChangeRefusedException(Reason reason, String practiceSlug, String message) {
        super(message);
        this.reason = reason;
        this.practiceSlug = practiceSlug;
    }

    public Reason reason() {
        return reason;
    }

    public String practiceSlug() {
        return practiceSlug;
    }

    @Override
    public String getMessage() {
        return Objects.requireNonNull(super.getMessage());
    }
}
