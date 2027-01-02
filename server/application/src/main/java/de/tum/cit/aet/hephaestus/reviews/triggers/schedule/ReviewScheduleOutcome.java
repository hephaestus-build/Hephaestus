package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

public enum ReviewScheduleOutcome {
    OPENED,

    SKIPPED_DISABLED,
    SKIPPED_NOT_DUE,

    SKIPPED_WORKSPACE_UNAVAILABLE,

    SKIPPED_BATCH_UNDER_WAY,

    SKIPPED_EMPTY_SCOPE,

    SKIPPED_SCOPE_TOO_LARGE,
}
