package de.tum.cit.aet.hephaestus.context.sync.inbox;

public final class InboxMetricNames {
    public static final String CLAIM_FAILURES = "integration.inbox.claim.failures";
    public static final String BACKLOG = "integration.inbox.backlog";
    public static final String OLDEST_DUE_SECONDS = "integration.inbox.oldest.due.seconds";
    public static final String OLDEST_LOCK_WAIT_SECONDS = "integration.inbox.oldest.lock.wait.seconds";
    public static final String NEWEST_FAILED_TIMESTAMP_SECONDS = "integration.inbox.newest_failed.timestamp_seconds";
    public static final String RETRY = "integration.inbox.retry";
    public static final String FAILED_EVENTS = "integration.inbox.failed.events";
    public static final String RETENTION_FAILURES = "integration.inbox.retention.failures";
    public static final String EVENT_DROPPED = "integration.event.dropped";
    public static final String EVENT_LAG = "integration.event.lag";
    public static final String EVENT_PROCESS_DURATION = "integration.event.process.duration";
    public static final String EVENT_UNANSWERED = "integration.event.unanswered";
    public static final String WEBHOOK_REJECTED = "webhook.rejected";

    private InboxMetricNames() {}
}
