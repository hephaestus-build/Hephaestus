package de.tum.cit.aet.hephaestus.connections.connection;

public final class ConnectionMetricNames {

    public static final String CONNECTION_PROBLEMS = "integration.connection.problems";
    public static final String CREDENTIAL_ROTATION_FAILURES = "integration.credential.rotation.failures";
    public static final String INTEGRATION_INBOX_BACKLOG = "integration.inbox.backlog";
    public static final String INTEGRATION_INBOX_BACKLOG_SAMPLER_FAILURES =
            "integration.inbox.backlog.sampler.failures";
    public static final String INTEGRATION_INBOX_OLDEST_DUE_SECONDS = "integration.inbox.oldest.due.seconds";
    public static final String INTEGRATION_INBOX_OLDEST_LOCK_WAIT_SECONDS =
            "integration.inbox.oldest.lock.wait.seconds";
    public static final String INTEGRATION_INBOX_NEWEST_DEAD_TIMESTAMP_SECONDS =
            "integration.inbox.newest_dead.timestamp_seconds";
    public static final String INTEGRATION_INBOX_RETRY = "integration.inbox.retry";
    public static final String INTEGRATION_INBOX_DEAD_LETTERS = "integration.inbox.dead.letters";
    public static final String INBOX_RETENTION_FAILURES = "integration.inbox.retention.failures";
    public static final String INTEGRATION_EVENT_DROPPED = "integration.event.dropped";
    public static final String INTEGRATION_EVENT_LAG = "integration.event.lag";
    public static final String INTEGRATION_EVENT_PROCESS_DURATION = "integration.event.process.duration";
    public static final String INTEGRATION_PROVIDER_RESOURCE_CLEANUP_ATTEMPTS =
            "integration.provider_resource_cleanup.attempts";
    public static final String INTEGRATION_PROVIDER_RESOURCE_CLEANUP_OPEN =
            "integration.provider_resource_cleanup.open";
    public static final String OAUTH_STATE_NONCE_PRUNED = "oauth.state.nonce.pruned";
    public static final String WEBHOOK_PUBLISH = "webhook.publish";
    public static final String WEBHOOK_REJECTED = "webhook.rejected";
    public static final String WEBHOOK_UNHANDLED = "webhook.unhandled";

    private ConnectionMetricNames() {}
}
