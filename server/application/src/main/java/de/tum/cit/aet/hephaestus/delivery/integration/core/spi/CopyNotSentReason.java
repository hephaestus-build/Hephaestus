package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

/** A writer's reason for stopping this attempt. It says nothing about an earlier attempt's visibility. */
public enum CopyNotSentReason {
    RATE_LIMITED("The provider's rate limit blocked the write."),
    REVIEWED_VERSION_UNREADABLE("Hephaestus could not read the reviewed revision."),
    TARGET_UNAVAILABLE("Hephaestus could not resolve the work with the current connection."),
    FENCE_REFUSED("The write fence refused the request."),
    REVIEW_CONFLICT("An existing review conflicts with the package."),
    PENDING_REVIEW_MISSING("The notes have no matching pending review."),
    DIFF_VERSION_UNAVAILABLE("Hephaestus could not read the reviewed diff."),
    ANCHOR_SIDE_MISSING("A line note has no side of the diff."),
    ANCHOR_VERSION_MISSING("A note on the old side has no base revision."),
    DISCUSSION_READ_INCOMPLETE("Hephaestus could not read the complete discussion."),
    COMMAND_AMBIGUOUS("More than one note matched the review command."),
    COMMAND_INVALID("Hephaestus could not verify the command discussion or its visibility."),
    DRAFT_CONFLICT("An unrelated or changed draft prevents publication."),
    PREPARATION_FAILED("Hephaestus could not prepare the write."),
    DRAFTS_DISCARDED("Provider proved the copy was not created.");

    private final String detail;

    CopyNotSentReason(String detail) {
        this.detail = detail;
    }

    /** The copy detail keeps a stable code and never includes a provider message or note text. */
    public String error() {
        return this == DRAFTS_DISCARDED ? detail : "No write was sent (" + name() + "). " + detail;
    }
}
