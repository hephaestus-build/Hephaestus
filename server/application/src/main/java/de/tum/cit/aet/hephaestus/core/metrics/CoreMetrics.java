package de.tum.cit.aet.hephaestus.core.metrics;

import org.springframework.modulith.NamedInterface;

@NamedInterface("metric-names")
public final class CoreMetrics {

    public static final String ACTION_ATTEMPTS = "action.attempts";
    public static final String ACTION_ENDED = "action.ended";
    public static final String ACTION_BACKLOG = "action.backlog";
    public static final String ACTION_OLDEST_DUE_SECONDS = "action.oldest_due_seconds";
    public static final String ACTION_BACKLOG_SAMPLER_FAILURES = "action.backlog.sampler.failures";
    public static final String ACTION_WORK_COPY_BLOCKED_LANES = "action.work_copy_blocked_lanes";
    public static final String ACTION_WORK_COPY_OLDEST_BLOCKED_SECONDS = "action.work_copy_oldest_blocked_seconds";
    public static final String ACTION_RECORD_FAILED = "action.record.failed";
    public static final String RESTORE_CHECK_OLDEST_PENDING_SECONDS = "restore.check.oldest_pending_seconds";
    public static final String APPLICATION_BUILD_INFO = "application.build.info";
    public static final String AUTHORITY_REFUSED = "authority.refused";
    public static final String AUTH_AUDIT_WRITE_FAILED = "auth.audit.write_failed";
    public static final String AUTH_CLIENT_ROTATION_GRACE = "auth.client_session.rotation_grace";
    public static final String AUTH_ISSUED_JWT_PRUNED = "auth.issued_jwt.pruned";
    public static final String AUTH_LOGIN = "auth.login";
    public static final String AUTH_RATELIMIT_BACKEND_ERROR = "auth.ratelimit.backend_error";
    public static final String AUTH_RATELIMIT_BLOCKED = "auth.ratelimit.blocked";
    public static final String AUTH_REVOCATION_CHECK_FAILED = "auth.revocation.check_failed";
    public static final String AUTH_STEP_UP_DENIED = "auth.step_up.denied";
    public static final String AUTH_TOKEN_REFRESH = "auth.token.refresh";
    public static final String AUTH_TOKEN_REFRESH_RESULT = "auth.token.refresh.result";
    public static final String BROWSER_FAULTS = "browser.faults";
    public static final String BROWSER_FAULTS_REFUSED = "browser.faults.refused";
    public static final String DATABASE_TRANSACTION_DURATION = "database.transaction.duration";
    public static final String DATABASE_TRANSACTION_HTTP_REQUESTS = "database.transaction.http.requests";
    public static final String DATABASE_WAL_ARCHIVE_FAILING = "database.wal.archive.failing";
    public static final String DATABASE_BACKUP_AGE = "database.backup.age";
    public static final String DATABASE_BACKUP_CONFIGURED = "database.backup.configured";
    public static final String DATABASE_BACKUP_SAMPLE_FAILURES = "database.backup.sample.failures";
    public static final String DATABASE_WAL_ARCHIVE_SAMPLE_FAILURES = "database.wal.archive.sample.failures";
    public static final String DATABASE_SIZE = "database.size.bytes";
    public static final String DATABASE_VOLUME_CAPACITY = "database.volume.capacity.bytes";
    public static final String DATABASE_SIZE_SAMPLER_FAILURES = "database.size.sampler.failures";
    public static final String MAINTENANCE_BARRIER_RAISED = "maintenance.barrier.raised";
    public static final String MCP_AUTH_REFUSALS = "mcp.auth.refusals";
    public static final String MCP_TOOL_CALLS = "mcp.tool.calls";
    public static final String PERSON_DATA_ERASURE_FAILURES = "person.data.erasure.failures";
    /** An erasure pass that left its request for a later pass: a lock wait outlasted the lock timeout. */
    public static final String PERSON_DATA_ERASURE_DEFERRALS = "person.data.erasure.deferrals";
    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String PERSON_DATA_SLACK_REPLY_DELETES = "person.data.slack.reply.deletes";
    /** Erasing requests that wait for Slack to answer their deletes. */
    public static final String PERSON_DATA_ERASURE_WAITING = "person.data.erasure.waiting";
    /** The age of the oldest wait, in seconds; 0 when no request waits. */
    public static final String PERSON_DATA_ERASURE_WAITING_OLDEST = "person.data.erasure.waiting.oldest.seconds";
    /** Reply deletes that still may run and whose latest answer was {@code code}. */
    public static final String PERSON_DATA_SLACK_REPLY_DELETES_BLOCKED = "person.data.slack.reply.deletes.blocked";
    /** The age of the oldest request that waits for the person-data copy fence, in seconds; 0 when none waits. */
    public static final String PERSON_DATA_COPY_FENCE_WAITING_OLDEST = "person.data.copy.fence.waiting.oldest.seconds";
    /**
     * Research releases that an erasure recovery replayed without the restored database holding their disclosure. The
     * counter exists at 0 when recovery starts, so a scrape shows a clean run.
     */
    public static final String PRIVACY_RECOVERY_RELEASES_WITHOUT_DISCLOSURE =
            "hephaestus.privacy.recovery.releases.without.disclosure";

    public static final String PRIVACY_JOURNAL_BUCKET_VERIFIED = "privacy.journal.bucket.verified";
    public static final String PRIVACY_JOURNAL_SHIPPING_LAG = "privacy.journal.shipping.lag";
    public static final String PRIVACY_JOB_AFFECTED = "privacy.job.affected";
    public static final String PRIVACY_JOB_COMPLETED = "privacy.job.completed";
    public static final String PRIVACY_JOURNAL_BACKUP_HORIZON_UNAVAILABLE =
            "privacy.journal.backup.horizon.unavailable";
    public static final String TENANCY_PARSE_FAILURE_TOTAL = "tenancy.parse_failure.total";
    public static final String TENANCY_VIOLATION_TOTAL = "tenancy.violation.total";
    public static final String WEB_VITAL_DURATION = "web.vital.duration";
    public static final String WEB_VITAL_LAYOUT_SHIFT = "web.vital.layout_shift";

    private CoreMetrics() {}

    /** How long a taker waited for the team redaction lock, by taker. */
    public static final String TEAM_REDACTION_LOCK_WAIT = "team.redaction.lock.wait";
}
