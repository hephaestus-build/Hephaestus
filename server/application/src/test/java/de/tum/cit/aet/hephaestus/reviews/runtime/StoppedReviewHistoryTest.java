package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.ArchivedEvidence;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
class StoppedReviewHistoryTest {
    private static final UUID REVIEW = new UUID(0, 1);
    private static final UUID JOB = new UUID(0, 2);
    private static final UUID FIRST = new UUID(0, 3);
    private static final UUID LAST = new UUID(0, 4);
    private static final UUID COPY = new UUID(0, 5);
    private static final UUID PRIOR = new UUID(0, 6);
    private static final UUID STEP = new UUID(0, 7);
    private static final UUID PRIVATE = new UUID(0, 8);
    private static final UUID CLEARED = new UUID(0, 9);
    private static final UUID READER = new UUID(0, 10);
    private static final Duration RETENTION = Duration.ofDays(14);
    private static final String PRIVATE_TEXT = """
        {"feedbackReader": {"person": 17}, "feedbackReaderId": "%s"}
        """.formatted(READER).strip();

    private static final class Archive implements ArchivedEvidence {
        final Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        final Map<UUID, Trace> traces = new HashMap<>();

        Archive() {
            traces.put(PRIOR, new Trace(end.plus(RETENTION), Map.of(STEP, "{\"text\": \"earlier\"}"), null, null));
            traces.put(COPY, new Trace(end.plus(RETENTION), Map.of(PRIVATE, PRIVATE_TEXT), "{\"output\": 1}", "{}"));
        }

        @Override
        public Optional<Receipt> receipt(long workspace, UUID review, UUID copy) {
            assertThat(workspace).isEqualTo(7);
            assertThat(review).isEqualTo(REVIEW);
            return Optional.of(new Receipt(end.minusSeconds(1), false));
        }

        @Override
        public Optional<Trace> trace(long workspace, UUID review, UUID job, UUID copy) {
            assertThat(workspace).isEqualTo(7);
            assertThat(review).isEqualTo(REVIEW);
            assertThat(job).isEqualTo(JOB);
            return Optional.ofNullable(traces.get(copy));
        }
    }

    @Test
    void shouldKeepBothRunsAndAllChargesWhenFilesHaveExpiredAndOneStepWasCleared() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_review_history");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var archive = new Archive();
            var history = new StoppedReviewHistory(connection, archive, RETENTION);
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            seed(jdbc, archive);
            assertThatThrownBy(() -> history.inspect(7)).isInstanceOf(IllegalStateException.class);
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            var report = history.inspect(7);
            assertThat(report.ready()).isTrue();
            assertThat(report.jobs()).isOne();
            assertThat(report.runs()).isEqualTo(2);
            assertThat(report.steps()).isEqualTo(3);
            assertThat(report.details().retainedSteps()).isEqualTo(2);
            assertThat(report.details().retainedOutputs()).isOne();
            assertThat(report.details().retainedCaptures()).isOne();
            assertThat(report.ledger().receipts()).isEqualTo(3);
            assertThat(report.ledger().stepReceipts()).isEqualTo(2);
            assertThat(report.ledger().calls()).isEqualTo(5);
            assertThat(report.ledger().measuredUsd()).isEqualByComparingTo("0.401001");
            assertThat(report.ledger().reservedUsd()).isEqualByComparingTo("0.5");
            assertThat(report.ledger().unpriced()).isOne();
            var detached = history.inspectDetached();
            assertThat(detached.receipts()).isEqualTo(2);
            assertThat(detached.calls()).isEqualTo(4);
            assertThat(detached.measuredUsd()).isEqualByComparingTo("2.7");
            jdbc.execute("SET TIME ZONE 'America/New_York'");
            assertThat(history.transfer(7, report)).isEqualTo(report);
            assertThat(history.transfer(7, report)).isEqualTo(report);
            assertThat(history.inspectDetached()).isEqualTo(detached);
            assertThat(history.inspectLedger(7)).isEqualTo(report.ledger());
            assertThat(jdbc.queryForList("""
                SELECT run_id FROM review_assignment WHERE workspace_id=7 AND job_id=?
                  AND ended_at IS NOT NULL AND start_ack_at IS NULL
                  AND workflow_version#>>'{practices,0,versionId}'='101'
                """, UUID.class, JOB)).containsExactlyInAnyOrder(FIRST, LAST);
            assertThat(jdbc.queryForList("""
                SELECT step_id FROM run_event WHERE workspace_id=7 AND run_id=? AND evidence_copy_id=? AND step_id IS NOT NULL
                ORDER BY position
                """, UUID.class, LAST, COPY)).containsExactly(PRIVATE, CLEARED);
            assertThat(jdbc.queryForObject("""
                SELECT event->>'reason' FROM run_event WHERE workspace_id=7 AND run_id=? AND position=2
                """, String.class, FIRST)).isEqualTo("HANDED_OFF");
            assertThat(jdbc.queryForObject("""
                SELECT event->>'reason' FROM run_event WHERE workspace_id=7 AND run_id=? AND position=1
                  AND step_id=? AND evidence_copy_id=?
                """, String.class, FIRST, STEP, PRIOR))
                    .isEqualTo("INTERRUPTED");
            assertThat(jdbc.queryForObject("""
                SELECT event::text FROM run_event WHERE workspace_id=7 AND step_id=?
                """, String.class, PRIVATE))
                    .contains("\"private\": true")
                    .doesNotContain("restricted", "feedbackReader", READER.toString());
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM run_event e JOIN review_assignment a USING(workspace_id,run_id)
                JOIN llm_usage_event u ON u.workspace_id=e.workspace_id AND u.source_id=a.job_id
                  AND u.review_step_id=e.step_id AND u.run_id=e.run_id
                WHERE e.workspace_id=7 AND a.review_id=? AND a.job_id=?
                """, Long.class, REVIEW, JOB)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM run_event WHERE workspace_id=8", Long.class))
                    .isZero();
            assertThat(jdbc.queryForObject("""
                SELECT e.evidence_copy_id FROM run_event e JOIN review_assignment a USING(workspace_id,run_id)
                WHERE a.workspace_id=7 AND a.job_id=? AND a.run_id=? AND e.position=a.last_position
                  AND e.event->'job'->>'previousRun'=? AND e.step_id IS NULL
                """, UUID.class, JOB, LAST, FIRST.toString()))
                    .isEqualTo(COPY);
            jdbc.update("UPDATE run_event SET event='{}' WHERE workspace_id=7 AND step_id=?", STEP);
            assertThatThrownBy(() -> history.transfer(7, report)).hasMessageContaining("does not match");
            assertThat(connection.getAutoCommit()).isTrue();
        }
    }

    @Test
    void shouldRefuseMissingShortenedOrChangedHistoryAndRollBackAnIncompleteWrite() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_review_refusals");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var archive = new Archive();
            var history = new StoppedReviewHistory(connection, archive, RETENTION);
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            seed(jdbc, archive);
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            var report = history.inspect(7);
            jdbc.update("UPDATE review_step SET job_id=? WHERE workspace_id=7 AND id=?", FIRST, CLEARED);
            assertThat(history.inspect(7).invalidSteps()).isOne();
            jdbc.update("UPDATE review_step SET job_id=? WHERE workspace_id=7 AND id=?", JOB, CLEARED);
            jdbc.update("UPDATE llm_usage_event SET call_state='OPEN' WHERE workspace_id=7 AND run_id=?", LAST);
            assertThat(history.inspect(7).ready()).isFalse();
            jdbc.update("UPDATE llm_usage_event SET call_state='ENDED' WHERE workspace_id=7 AND run_id=?", LAST);
            jdbc.update("UPDATE review_job SET evidence_copy_id=NULL WHERE workspace_id=7 AND id=?", JOB);
            assertThat(history.inspect(7).details().missing()).isEqualTo(2);
            jdbc.update("UPDATE review_job SET evidence_copy_id=? WHERE workspace_id=7 AND id=?", COPY, JOB);
            jdbc.update("UPDATE review_job SET completed_at=NULL WHERE workspace_id=7 AND id=?", JOB);
            assertThat(history.inspect(7).details().missing()).isEqualTo(4);
            jdbc.update(
                    "UPDATE review_job SET completed_at=? WHERE workspace_id=7 AND id=?",
                    Timestamp.from(archive.end),
                    JOB);
            var saved = archive.traces.remove(COPY);
            var missing = history.inspect(7);
            assertThat(missing.details().missing()).isEqualTo(3);
            assertThatThrownBy(() -> history.transfer(7, missing)).isInstanceOf(IllegalStateException.class);
            archive.traces.put(
                    COPY,
                    new ArchivedEvidence.Trace(
                            archive.end.plusSeconds(1), Map.of(PRIVATE, PRIVATE_TEXT), "{\"output\": 1}", "{}"));
            assertThat(history.inspect(7).details().mismatchedCopies()).isOne();
            archive.traces.put(
                    COPY,
                    new ArchivedEvidence.Trace(
                            archive.end.plus(RETENTION),
                            Map.of(PRIVATE, PRIVATE_TEXT, CLEARED, "{}"),
                            "{\"output\": 1}",
                            "{}"));
            assertThat(history.inspect(7).details().mismatchedCopies()).isOne();
            archive.traces.put(
                    COPY,
                    new ArchivedEvidence.Trace(
                            archive.end.plus(RETENTION), Map.of(PRIVATE, "{}"), "{\"output\": 1}", "{}"));
            assertThat(history.inspect(7).details().mismatchedCopies()).isOne();
            archive.traces.put(COPY, Objects.requireNonNull(saved));
            jdbc.update("UPDATE review_step SET reader_id=19 WHERE workspace_id=7 AND id=?", PRIVATE);
            assertThat(history.inspect(7).invalidSteps()).isOne();
            jdbc.update("UPDATE review_step SET reader_id=17 WHERE workspace_id=7 AND id=?", PRIVATE);
            jdbc.update(
                    "UPDATE review_job SET input=jsonb_set(input,'{assignments,0,reviewId}',to_jsonb(?::uuid)) WHERE"
                            + " workspace_id=7",
                    FIRST);
            assertThat(history.inspect(7).invalidJobs()).isOne();
            jdbc.update(
                    "UPDATE review_job SET input=jsonb_set(input,'{assignments,0,reviewId}',to_jsonb(?::uuid)) WHERE"
                            + " workspace_id=7",
                    REVIEW);
            jdbc.update("UPDATE agent_run SET state='LEASED' WHERE workspace_id=7 AND id=?", LAST);
            assertThat(history.inspect(7).invalidJobs()).isOne();
            jdbc.update("UPDATE agent_run SET state='ENDED' WHERE workspace_id=7 AND id=?", LAST);
            jdbc.update(
                    "UPDATE llm_usage_event SET review_step_id=? WHERE workspace_id=7 AND run_id=?", CLEARED, FIRST);
            assertThatThrownBy(() -> history.transfer(7, report)).hasMessageContaining("changed");
            jdbc.update("UPDATE llm_usage_event SET review_step_id=? WHERE workspace_id=7 AND run_id=?", STEP, FIRST);
            jdbc.execute("ALTER TABLE run_event ADD CHECK (position < 3)");
            assertThatThrownBy(() -> history.transfer(7, report)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM review_assignment WHERE workspace_id=7", Long.class))
                    .isZero();
            jdbc.update("UPDATE review_job SET completed_at=now()-interval '16 days' WHERE workspace_id=7");
            archive.traces.clear();
            var expired = history.inspect(7);
            assertThat(expired.details().expired()).isEqualTo(4);
            assertThat(expired.ready()).isTrue();
        }
    }

    @Test
    void shouldPreserveTheStopWithoutInventingAnAttemptWhenAJobNeverStarted() throws SQLException {
        var db = PostgreSQLTestContainer.createDatabase("hephaestus_review_unstarted");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var archive = new Archive();
            var history = new StoppedReviewHistory(connection, archive, RETENTION);
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            seed(jdbc, archive);
            jdbc.execute("SELECT pg_advisory_lock(" + MaintenanceBarrier.MIGRATION_LOCK + ")");
            assertThat(history.inspect(8).orphanRuns()).isOne();
            UUID review = new UUID(0, 12);
            UUID run = new UUID(0, 13);
            jdbc.update("INSERT INTO review VALUES (9,?,'CANCELLED')", review);
            jdbc.update("""
                INSERT INTO review_job(workspace_id,id,review_id,run_id,status,processing_status,completed_at,
                    input,attempt,submitted_at,cancellation_reason,trace_id)
                VALUES (9,?,?,?,'CANCELLED','DONE',now(),'{"itemId":4,"assignments":[]}',-1,now(),
                    'CANCELLED_BY_REQUESTER','00000000000000000000000000000011')
                """, new UUID(0, 14), review, run);
            jdbc.update("""
                INSERT INTO agent_run VALUES (9,?,'REVIEW','ENDED','NOT_STARTED',0,now(),NULL,now())
                """, run);
            var report = history.inspect(9);
            assertThat(report.ledger().receipts()).isZero();
            assertThat(report.steps()).isZero();
            assertThat(history.transfer(9, report)).isEqualTo(report);
            assertThat(jdbc.queryForObject("""
                SELECT event->'job'->>'traceId' FROM run_event WHERE workspace_id=9 AND run_id=?
                  AND position=1 AND step_id IS NULL AND evidence_copy_id IS NULL
                  AND event->>'reason'='NOT_STARTED' AND event->>'startedAt' IS NULL
                  AND event->'job'->>'attempt'='-1'
                """, String.class, run)).isEqualTo("00000000000000000000000000000011");
        }
    }

    private static void seed(JdbcTemplate jdbc, Archive archive) {
        jdbc.execute("""
            CREATE TABLE review(workspace_id bigint,id uuid,status text,runtime_manifest_id uuid,runtime_pin jsonb);
            CREATE TABLE review_practice(workspace_id bigint,review_id uuid,practice_id bigint,practice_version_id bigint);
            CREATE TABLE review_job(workspace_id bigint,id uuid,review_id uuid,run_id uuid,handed_off_run_id uuid,
                status text,processing_status text,completed_at timestamptz,input jsonb,attempt int,evidence_copy_id uuid,
                output jsonb,capture jsonb,submitted_at timestamptz,started_at timestamptz,execution_started_at timestamptz,
                outcome text,cancellation_reason text,trace_id text,admitted_at timestamptz);
            CREATE TABLE agent_run(workspace_id bigint,id uuid,kind text,state text,stop_reason text,attempt int,
                created_at timestamptz,started_at timestamptz,ended_at timestamptz);
            CREATE TABLE review_step(workspace_id bigint,id uuid,job_id uuid,run_id uuid,evidence_copy_id uuid,
                status text,reason text,ended_at timestamptz,asked_at timestamptz,content jsonb,reader_id bigint,
                reader_key uuid,phase text,kind text,call_key text,job_attempt int,parent_id uuid,model text,effort text,
                started_at timestamptz);
            CREATE TABLE llm_usage_event(workspace_id bigint,id uuid DEFAULT gen_random_uuid(),source_id uuid,
                run_id uuid,review_step_id uuid,total_calls int,pricing_state text,call_state text,cost_usd numeric,
                cost_bound_usd numeric);
            CREATE TABLE review_assignment(workspace_id bigint,review_id uuid,job_id uuid,run_id uuid PRIMARY KEY,
                workflow_version jsonb,dependencies jsonb,queued_at timestamptz,last_start_attempt_at timestamptz,
                start_ack_at timestamptz,ended_at timestamptz,last_position bigint);
            CREATE TABLE run_event(workspace_id bigint,run_id uuid REFERENCES review_assignment,
                position bigint,step_id uuid,evidence_copy_id uuid,digest text,event jsonb,
                PRIMARY KEY(workspace_id,run_id,position))
            """);
        jdbc.update("INSERT INTO review VALUES (7,?,'PARTIAL')", REVIEW);
        jdbc.update("INSERT INTO review_practice VALUES (7,?,11,101),(8,?,11,202)", REVIEW, REVIEW);
        jdbc.update("""
            INSERT INTO review_job VALUES (7,?,?,?,?,'COMPLETED','DONE',?,
                jsonb_build_object('itemId',4,'assignments',jsonb_build_array(
                  jsonb_build_object('reviewId',?::uuid,'itemId',4,'practiceId',11))),
                1,?,'{"output":1}','{}',now(),now(),now())
            """, JOB, REVIEW, LAST, FIRST, Timestamp.from(archive.end), REVIEW, COPY);
        jdbc.update("""
            INSERT INTO agent_run VALUES (7,?,'REVIEW','ENDED','HANDED_OFF',0,now(),now(),now()),
                (7,?,'REVIEW','ENDED','COMPLETED',1,now(),now(),now()),
                (8,gen_random_uuid(),'REVIEW','LEASED',NULL,0,now(),now(),NULL)
            """, FIRST, LAST);
        jdbc.update(
                """
                INSERT INTO review_step VALUES
                    (7,?,?,?,?,'STOPPED','INTERRUPTED',now(),now(),'{"text":"earlier"}',NULL,NULL,'first','WORKFLOW','a',0),
                    (7,?,?,?,?,'SUCCEEDED',NULL,now(),now(),?::jsonb,17,?,'restricted','AGENT','b',1),
                    (7,?,?,?,?,'SUCCEEDED',NULL,now(),now(),NULL,NULL,NULL,'last','AGENT','c',1)
                """, STEP, JOB, FIRST, PRIOR, PRIVATE, JOB, LAST, COPY, PRIVATE_TEXT, READER, CLEARED, JOB, LAST, COPY);
        jdbc.update("""
            INSERT INTO llm_usage_event VALUES
                (7,DEFAULT,?,?,?,1,'PRICED','ENDED',0.001001,NULL),
                (7,DEFAULT,?,?,?,1,'UNPRICED','ENDED',NULL,0.5),
                (7,DEFAULT,?,NULL,NULL,3,'PRICED','ENDED',0.4,NULL),
                (8,DEFAULT,gen_random_uuid(),NULL,NULL,1,'PRICED','ENDED',1,NULL),
                (NULL,DEFAULT,gen_random_uuid(),NULL,NULL,3,'PRICED','ENDED',2.2,NULL),
                (NULL,DEFAULT,NULL,NULL,NULL,1,'PRICED','ENDED',0.5,NULL)
            """, JOB, FIRST, STEP, JOB, LAST, PRIVATE, JOB);
    }
}
