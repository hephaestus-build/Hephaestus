package de.tum.cit.aet.hephaestus.work.activity;

/**
 * The kinds of act that a stored activity event can have.
 *
 * <p>{@code ActivityEventListener} and {@code ActivityLedgerRepository} write only the kinds that Activity shows, which
 * {@link de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind} lists. The other constants stay because events
 * that an earlier release stored have those kinds, and the data export still reads them.
 */
public enum ActivityEventType {
    // Pull Request Lifecycle (Speed metrics)
    /** Pull request created - starts the lead time clock */
    PULL_REQUEST_OPENED("pull_request.opened"),
    /** Pull request merged - ends the lead time clock */
    PULL_REQUEST_MERGED("pull_request.merged"),
    /** Pull request closed without merge */
    PULL_REQUEST_CLOSED("pull_request.closed"),
    /** Pull request reopened - lifecycle tracking */
    PULL_REQUEST_REOPENED("pull_request.reopened"),
    /** Pull request marked ready for review (draft->ready transition) */
    PULL_REQUEST_READY("pull_request.ready"),
    /** Pull request converted to draft (ready->draft transition) */
    PULL_REQUEST_DRAFTED("pull_request.drafted"),

    // Review Lifecycle (Effectiveness metrics)
    /** Review approved - ends "time to approval" clock */
    REVIEW_APPROVED("review.approved"),
    /** Review requested changes */
    REVIEW_CHANGES_REQUESTED("review.changes_requested"),
    /** Review with comments only (no approval/rejection) */
    REVIEW_COMMENTED("review.commented"),
    /** Review dismissed - the original review stays counted */
    REVIEW_DISMISSED("review.dismissed"),

    // Comments
    /** Comment created on issue or pull request (general discussion) */
    COMMENT_CREATED("comment.created"),
    /** Inline code review comment created (higher-value feedback) */
    REVIEW_COMMENT_CREATED("review_comment.created"),

    // Review Threads (Code review effectiveness metrics)
    /** Review thread resolved - indicates addressed feedback */
    REVIEW_THREAD_RESOLVED("review_thread.resolved"),
    /** Review thread unresolved - indicates reopened discussion */
    REVIEW_THREAD_UNRESOLVED("review_thread.unresolved"),

    // Issue Lifecycle (Work tracking)
    /** Issue created - drives work creation */
    ISSUE_CREATED("issue.created"),
    /** Issue closed - work completion signal */
    ISSUE_CLOSED("issue.closed"),
    /** Issue reopened - work resumption signal */
    ISSUE_REOPENED("issue.reopened");

    private final String value;

    ActivityEventType(String value) {
        this.value = value;
    }

    /**
     * Get the string value stored in the database.
     */
    public String getValue() {
        return value;
    }

    /**
     * Convert from database string value to enum.
     *
     * @param value the database value
     * @return the matching enum
     * @throws IllegalArgumentException if value is null or unknown
     */
    public static ActivityEventType fromValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Event type value cannot be null");
        }
        for (ActivityEventType type : values()) {
            if (type.value.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown event type: " + value);
    }

    @Override
    public String toString() {
        return value;
    }
}
