package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRetentionProperties;
import de.tum.cit.aet.hephaestus.work.evidence.ArchivedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stopped upgrade only. Each original run gets a closed assignment. One job can have two runs and
 * several practice versions. The frozen practice version owns the workflow link, even for blocked versions.
 * Work keeps the words under the original copy and step IDs. The usage ledger keeps the charges.
 */
@NamedInterface(name = "stopped-upgrade", propagate = false)
public final class StoppedReviewHistory {
    private final Connection session;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ArchivedEvidence evidence;
    private final Duration retention;

    public StoppedReviewHistory(Connection session, ArchivedEvidence evidence, Duration payloadRetention) {
        if (!payloadRetention.isPositive()) throw new IllegalArgumentException("Expected a positive retention period");
        this.evidence = evidence;
        this.retention = payloadRetention;
        this.session = session;
        var source = new SingleConnectionDataSource(session, true);
        jdbc = new JdbcTemplate(source);
        jdbc.setFetchSize(512);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** The previous server could keep the steps of a review longer than the evidence store keeps any copied text. */
    public static Duration retention(Environment environment) {
        var configured = Binder.get(environment)
                .bindOrCreate("hephaestus.agent", ReviewRetentionProperties.class)
                .payloadRetention();
        return configured.compareTo(PinnedEvidence.LONGEST) < 0 ? configured : PinnedEvidence.LONGEST;
    }

    /** The digest covers entire receipts, including rates, owners, attempts and nullable measurements. */
    @NamedInterface(name = "stopped-upgrade", propagate = false)
    public record Ledger(
            long receipts,
            long calls,
            long stepReceipts,
            long unpriced,
            long open,
            BigDecimal measuredUsd,
            BigDecimal reservedUsd,
            String digest) {}

    @NamedInterface(name = "stopped-upgrade", propagate = false)
    public record Details(
            long retainedSteps,
            long retainedOutputs,
            long retainedCaptures,
            long expired,
            long missing,
            long mismatchedCopies,
            String digest) {}

    @NamedInterface(name = "stopped-upgrade", propagate = false)
    public record Report(
            long workspace,
            long jobs,
            long runs,
            long steps,
            Details details,
            long invalidJobs,
            long invalidSteps,
            long orphanRuns,
            Ledger ledger,
            String digest) {
        public boolean ready() {
            return invalidJobs == 0
                    && invalidSteps == 0
                    && orphanRuns == 0
                    && details.missing() == 0
                    && details.mismatchedCopies() == 0
                    && ledger.open() == 0;
        }
    }

    public List<Long> workspaces() throws SQLException {
        return stopped(() -> jdbc.query("SELECT id FROM workspace ORDER BY id", (rs, row) -> rs.getLong(1)));
    }

    /** Call once on each side of the switch. Never infer a workspace from a soft source or a payer. */
    public Ledger inspectDetached() throws SQLException {
        return stopped(() -> ledger("workspace_id IS NULL"));
    }

    /** Inventory the source before the first object is written. Transfer verifies the archive against this report. */
    public Report inspectOriginals(long workspace) throws SQLException {
        requireWorkspace(workspace);
        return stopped(() -> inspectSource(workspace, new StoppedTraceCheck(jdbc, workspace, retention).counts(null)));
    }

    public Report inspect(long workspace) throws SQLException {
        requireWorkspace(workspace);
        var details = checkedDetails(workspace);
        return stopped(() -> inspectSource(workspace, details));
    }

    private Details checkedDetails(long workspace) throws SQLException {
        var traces = stopped(() -> new StoppedTraceCheck(jdbc, workspace, retention));
        return traces.counts(evidence);
    }

    public Report transfer(long workspace, Report inspected) throws SQLException {
        requireWorkspace(workspace);
        if (inspected.workspace() != workspace || !inspected.ready()) {
            throw new IllegalStateException("Review history is incomplete");
        }
        var details = checkedDetails(workspace);
        return stopped(() -> {
            if (!inspected.equals(inspectSource(workspace, details))
                    || !details.digest().equals(new StoppedTraceCheck(jdbc, workspace, retention).digest())) {
                throw new IllegalStateException("Review history changed or is incomplete");
            }
            // Replaying individual rows could restore erased history.
            if (count("SELECT count(*) FROM review_assignment WHERE workspace_id=? AND job_id IS NOT NULL", workspace)
                    == 0) {
                jdbc.update("""
                    INSERT INTO review_assignment
                      (workspace_id,review_id,job_id,run_id,workflow_version,dependencies,
                       queued_at,last_start_attempt_at,start_ack_at,ended_at,last_position)
                    """ + ASSIGNMENTS, workspace);
                jdbc.update("""
                    INSERT INTO run_event (workspace_id,run_id,position,step_id,evidence_copy_id,digest,event)
                    """ + EVENTS, workspace);
            }
            if (!inspected.digest().equals(fingerprint(workspace, SAVED_ASSIGNMENTS, SAVED_EVENTS))
                    || !inspected.ledger().equals(ledger("workspace_id=?", workspace))) {
                throw new IllegalStateException("Review history does not match the stopped records");
            }
            return inspected;
        });
    }

    private static void requireWorkspace(long workspace) {
        if (workspace <= 0) throw new IllegalArgumentException("Expected a workspace");
    }

    private <T> T stopped(Supplier<T> operation) throws SQLException {
        if (!session.getAutoCommit()
                || !Boolean.TRUE.equals(
                        jdbc.queryForObject("""
                            SELECT EXISTS (SELECT FROM pg_catalog.pg_locks
                              WHERE pid=pg_backend_pid() AND locktype='advisory' AND mode='ExclusiveLock' AND granted
                              AND (classid::int,objid::int)=(%s) AND objsubid=2)
                            AND NOT row_security_active('llm_usage_event')
                            """.formatted(MaintenanceBarrier.MIGRATION_LOCK), Boolean.class))) {
            throw new IllegalStateException("Review history requires the stopped migration session");
        }
        return Objects.requireNonNull(transaction.execute(status -> {
            jdbc.execute("SET LOCAL TIME ZONE 'UTC'");
            jdbc.execute("SET LOCAL row_security = off");
            return operation.get();
        }));
    }

    private Ledger ledger(String scope, Object... parameters) {
        return Objects.requireNonNull(jdbc.query(
                """
                    SELECT total_calls, review_step_id IS NOT NULL, pricing_state='UNPRICED', call_state='OPEN',
                        cost_usd, cost_bound_usd, encode(sha256(convert_to(to_jsonb(e)::text,'UTF8')),'hex')
                    FROM llm_usage_event e WHERE
                    """ + scope + " ORDER BY id",
                rs -> {
                    var digest = new CanonicalDigest();
                    long receipts = 0, calls = 0, attributed = 0, unpriced = 0, open = 0;
                    var measured = BigDecimal.ZERO;
                    var reserved = BigDecimal.ZERO;
                    while (rs.next()) {
                        receipts++;
                        calls += rs.getLong(1);
                        if (rs.getBoolean(2)) attributed++;
                        if (rs.getBoolean(3)) unpriced++;
                        if (rs.getBoolean(4)) open++;
                        var cost = rs.getBigDecimal(5);
                        var bound = rs.getBigDecimal(6);
                        if (rs.getBoolean(3) || rs.getBoolean(4)) {
                            if (bound != null) reserved = reserved.add(bound);
                        } else if (cost != null) measured = measured.add(cost);
                        digest.add(Objects.requireNonNull(rs.getString(7)));
                    }
                    return new Ledger(receipts, calls, attributed, unpriced, open, measured, reserved, digest.hex());
                },
                parameters));
    }

    private Report inspectSource(long workspace, Details details) {
        long jobs = count("SELECT count(*) FROM review_job WHERE workspace_id=?", workspace);
        long handoffs = count(
                "SELECT count(*) FROM review_job WHERE workspace_id=? AND handed_off_run_id IS NOT NULL", workspace);
        long steps = count("SELECT count(*) FROM review_step WHERE workspace_id=?", workspace);
        long invalidJobs = count("""
            SELECT count(*) FROM review_job j
            LEFT JOIN review v ON v.workspace_id=j.workspace_id AND v.id=j.review_id
            LEFT JOIN agent_run r ON r.workspace_id=j.workspace_id AND r.id=j.run_id
            LEFT JOIN agent_run h ON h.workspace_id=j.workspace_id AND h.id=j.handed_off_run_id
            WHERE j.workspace_id=? AND (
               v.id IS NULL OR v.status NOT IN ('COMPLETE','PARTIAL','FAILED','CANCELLED')
               OR v.runtime_manifest_id IS NOT NULL OR v.runtime_pin IS NOT NULL
               OR EXISTS (SELECT FROM jsonb_array_elements(j.input->'assignments') a
                   WHERE (a->>'reviewId') IS DISTINCT FROM j.review_id::text
                      OR (a->>'itemId') IS DISTINCT FROM (j.input->>'itemId') OR (a->>'practiceId') IS NULL)
               OR j.status NOT IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED')
               OR j.processing_status NOT IN ('DONE','FAILED') OR j.completed_at IS NULL
               OR r.ended_at IS NULL OR r.state<>'ENDED' OR r.kind<>'REVIEW' OR r.stop_reason='HANDED_OFF'
               OR (j.handed_off_run_id IS NOT NULL AND (h.ended_at IS NULL OR h.state<>'ENDED'
                   OR h.kind<>'REVIEW' OR h.stop_reason IS DISTINCT FROM 'HANDED_OFF')))
            """, workspace);
        long invalidSteps = count("""
            SELECT count(*) FROM review_step s
            LEFT JOIN review_job j ON j.workspace_id=s.workspace_id AND j.id=s.job_id
            WHERE s.workspace_id=? AND (j.id IS NULL OR s.ended_at IS NULL OR s.status='RUNNING'
               OR (s.reader_key IS NULL AND (s.content->'feedbackReader' IS NOT NULL OR s.content->'feedbackReaderId' IS NOT NULL))
               OR (s.content IS NOT NULL AND s.reader_key IS NOT NULL AND
                  (s.content->>'feedbackReaderId' IS DISTINCT FROM s.reader_key::text OR
                   (s.reader_id IS NOT NULL AND s.content->'feedbackReader'->>'person' IS DISTINCT FROM s.reader_id::text)))
               OR (s.run_id<>j.run_id AND s.run_id IS DISTINCT FROM j.handed_off_run_id))
            """, workspace);
        long orphanRuns = count("""
            SELECT count(*) FROM agent_run r WHERE r.workspace_id=? AND r.kind='REVIEW'
            AND NOT EXISTS (SELECT FROM review_job j WHERE j.workspace_id=r.workspace_id
                            AND (r.id=j.run_id OR r.id=j.handed_off_run_id))
            """, workspace);
        return new Report(
                workspace,
                jobs,
                jobs + handoffs,
                steps,
                details,
                invalidJobs,
                invalidSteps,
                orphanRuns,
                ledger("workspace_id=?", workspace),
                fingerprint(workspace, ASSIGNMENTS, EVENTS));
    }

    private long count(String sql, long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, workspace));
    }

    private String fingerprint(long workspace, String assignments, String events) {
        var digest = new CanonicalDigest().add(Long.toString(workspace));
        addRows(digest.add("runs"), assignments, "run_id", workspace);
        addRows(digest.add("events"), events, "run_id,position", workspace);
        return digest.hex();
    }

    private void addRows(CanonicalDigest digest, String query, String order, long workspace) {
        jdbc.query(
                "SELECT to_jsonb(history)::text FROM (" + query + ") history ORDER BY " + order,
                rs -> {
                    digest.add(Objects.requireNonNull(rs.getString(1)));
                },
                workspace);
    }

    private static final String RUNS = """
        FROM review_job j JOIN agent_run r ON r.workspace_id=j.workspace_id
          AND (r.id=j.run_id OR r.id=j.handed_off_run_id)
        WHERE j.workspace_id=?
        """;

    private static final String ASSIGNMENTS = """
        SELECT j.workspace_id,j.review_id,j.id AS job_id,r.id AS run_id,
          jsonb_build_object('historical',true,'itemId',(j.input->>'itemId')::bigint,'practices',
            ARRAY(SELECT jsonb_build_object('id',(a.value->>'practiceId')::bigint,'versionId',p.practice_version_id)
              FROM jsonb_array_elements(j.input->'assignments') WITH ORDINALITY a
              LEFT JOIN review_practice p ON p.workspace_id=j.workspace_id AND p.review_id=j.review_id
                AND p.practice_id=(a.value->>'practiceId')::bigint ORDER BY a.ordinality)) AS workflow_version,
          '[]'::jsonb AS dependencies,r.created_at AS queued_at,NULL::timestamptz AS last_start_attempt_at,
          NULL::timestamptz AS start_ack_at,r.ended_at,
          1+(SELECT count(*) FROM review_step s WHERE s.workspace_id=j.workspace_id
               AND s.job_id=j.id AND s.run_id=r.id) AS last_position
        """ + RUNS;

    private static final String SAVED_ASSIGNMENTS = """
        SELECT workspace_id,review_id,job_id,run_id,workflow_version,dependencies,queued_at,
               last_start_attempt_at,start_ack_at,ended_at,last_position
        FROM review_assignment WHERE workspace_id=? AND job_id IS NOT NULL
        """;

    // The final run owns the job output. An earlier run can point at a different copy in each step.
    private static final String EVENTS = """
        WITH runs AS (
          SELECT j.workspace_id,j.id AS job_id,r.id AS run_id,
            CASE WHEN r.id=j.run_id THEN j.evidence_copy_id END AS evidence_copy_id,
            jsonb_build_object('kind','historicalRun','startedAt',r.started_at,'endedAt',r.ended_at,
              'attempt',r.attempt,'reason',r.stop_reason,
              'job',CASE WHEN r.id=j.run_id THEN jsonb_build_object(
                'traceId',j.trace_id,'admittedAt',j.admitted_at,
                'submittedAt',j.submitted_at,'startedAt',j.started_at,'executionStartedAt',j.execution_started_at,
                'completedAt',j.completed_at,'status',j.status,'processing',j.processing_status,'attempt',j.attempt,
                'outcome',j.outcome,'cancellationReason',j.cancellation_reason,'previousRun',j.handed_off_run_id) END) AS summary
        """ + RUNS + """
        ), history AS (
          SELECT workspace_id,run_id,NULL::uuid AS step_id,evidence_copy_id,NULL::timestamptz AS asked_at,
            summary AS event FROM runs
          UNION ALL
          SELECT s.workspace_id,s.run_id,s.id,s.evidence_copy_id,s.asked_at,
            jsonb_build_object('kind','historicalStep','type',s.kind,'callKey',s.call_key,'attempt',s.job_attempt,
              'parentId',CASE WHEN s.reader_key IS NULL THEN s.parent_id END,
              'phase',CASE WHEN s.reader_id IS NULL THEN s.phase END,'model',s.model,'effort',s.effort,
              'feedback',s.reader_key IS NOT NULL,'private',s.reader_id IS NOT NULL,
              'status',s.status,'reason',s.reason,'askedAt',s.asked_at,'startedAt',s.started_at,'endedAt',s.ended_at)
          FROM review_step s JOIN runs r ON r.workspace_id=s.workspace_id AND r.job_id=s.job_id AND r.run_id=s.run_id
        )
        SELECT workspace_id,run_id,row_number() OVER (PARTITION BY run_id ORDER BY asked_at NULLS LAST,step_id) AS position,
               step_id,evidence_copy_id,encode(sha256(convert_to(event::text,'UTF8')),'hex') AS digest,event FROM history
        """;

    private static final String SAVED_EVENTS = """
        SELECT e.workspace_id,e.run_id,e.position,e.step_id,e.evidence_copy_id,e.digest,e.event
        FROM run_event e JOIN review_assignment a ON a.workspace_id=e.workspace_id AND a.run_id=e.run_id
        WHERE e.workspace_id=? AND a.job_id IS NOT NULL
        """;
}
