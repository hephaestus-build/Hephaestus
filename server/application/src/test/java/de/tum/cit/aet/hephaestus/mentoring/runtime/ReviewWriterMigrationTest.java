package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("database")
class ReviewWriterMigrationTest {
    private static final String CHANGELOG = "-refactor-mentor-team-review-runner.xml";
    private static final String INBOX_CHANGELOG = "-refactor-one-inbox-for-questions.xml";

    @Test
    void shouldWaitForUnfinishedReviewsAndKeepTheirHistoryWhenTheyFinish() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_writer_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        var jdbc = new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (981101, 'earlier-review', 'Earlier review', 'earlier-review', 'ORG', 'ACTIVE')
                """);
        jdbc.update("INSERT INTO account(id, display_name, status) VALUES (981102, 'Author', 'ACTIVE')");
        jdbc.update("""
                INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json, counts_json, completed_json)
                SELECT gen_random_uuid(), state, now(), now() + interval '1 day', 1,
                    '{"work_place_handoff":{"rows":[]},"result":{"rows":[]}}',
                    '{"work_place_handoff":2,"result":3}',
                    '{"work_place_handoff":{"count":2},"result":{"count":3}}'
                FROM (VALUES ('PREVIEW'), ('ERASING'), ('FAILED'), ('COMPLETE')) AS requests(state)
                """);
        var seeds = new MentorReviewFixture(jdbc, 981102, 981101);
        var withoutJob = MentorReviewFixture.reviewRow(jdbc, 981101);
        jdbc.update("""
                UPDATE review SET feedback_producer = 'MENTOR', status = 'RUNNING', sealed_at = now()
                WHERE workspace_id = 981101 AND id = ?
                """, withoutJob);
        var ordinary = seeds.running("LEGACY");
        jdbc.update("""
                INSERT INTO work_place_handoff(id, workspace_id, review_id, job_id, item_id, producer, payload,
                    payload_digest, expires_at, created_at)
                SELECT gen_random_uuid(), workspace_id, id, ?, item_id, 'LEGACY', '{}'::jsonb, ?, now() + interval '2 hours', now()
                FROM review WHERE id = ?
                """, ordinary.job(), MentorReviewFixture.DIGEST, ordinary.review());
        for (String producer : List.of("MENTOR", "WORK_PLACE")) {
            var active = seeds.running(producer);
            var run = RuntimeJobTestData.insertRun(jdbc, 981101, active.review(), "RUNNING", 0);
            jdbc.update("""
                    INSERT INTO review_job(id, review_id, workspace_id, status, run_id, attempt, processing_status, trace_id, input,
                        config_snapshot, submitted_at, started_at, feedback_producer)
                    VALUES (gen_random_uuid(), ?, 981101, 'RUNNING', ?, 0, 'NONE', 'trace', '{}'::jsonb, '{}'::jsonb, now(), now(), ?)
                    """, active.review(), run, producer);
            var unsettled = seeds.sealed(producer);
            var _ = RuntimeJobTestData.updateJobs(
                    jdbc, """
                    UPDATE review_job SET feedback_producer = ?, processing_status = ?
                    WHERE workspace_id = 981101 AND id = ?
                    """, producer, "MENTOR".equals(producer) ? "NONE" : "PENDING", unsettled.job());
            var waiting = seeds.sealed(producer);
            var opened = seeds.sealed(producer);
            var _ = seeds.receipt(opened.job(), List.of());
            seeds.handoff(opened.job());
            for (var sealed : List.of(waiting, opened)) {
                if ("MENTOR".equals(producer)) seeds.event(sealed, "now()");
                else seeds.placeEvent(sealed);
            }
            jdbc.update("""
                    INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)
                    VALUES (gen_random_uuid(), 981101, ?, 'WORK', 'OPEN')
                    """, waiting.review());
            openRequest(jdbc, opened.review());
        }

        assertThatThrownBy(() -> PracticeMigrationFixture.upgradeBefore(database, "prod", INBOX_CHANGELOG))
                .hasStackTraceContaining("2 reviews, 4 jobs, 2 events, 2 requests, 2 attempts, 2 open records");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_place_handoff", Integer.class))
                .isEqualTo(3);

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM person_data_request WHERE jsonb_exists(selections_json::jsonb, 'work_place_handoff')
                """, Integer.class)).isEqualTo(4);

        var _ = RuntimeJobTestData.updateJobs(jdbc, """
                UPDATE review_job SET status = 'COMPLETED', completed_at = now(), processing_status = 'DONE'
                WHERE workspace_id = 981101 AND feedback_producer IN ('MENTOR', 'WORK_PLACE')
                    AND processing_status IN ('NONE', 'PENDING')
                """);
        jdbc.update("""
                UPDATE review SET status = 'COMPLETE', completed_at = now()
                WHERE workspace_id = 981101 AND status = 'RUNNING' AND feedback_producer <> 'LEGACY' AND id <> ?
                """, withoutJob);
        jdbc.update(
                "UPDATE mentor_event SET disposition = 'RECORDED', reason = 'NO_REQUEST' WHERE disposition = 'PENDING'");
        jdbc.update("UPDATE mentor_attempt SET state = 'ENDED', end_reason = 'ANSWERED', ended_at = now()");
        jdbc.update(
                "UPDATE mentor_request SET state = 'FAILED', settled_at = now(), end_reason = 'PROVIDER_REFUSED', work_outcome = 'NOT_RUN'");
        jdbc.update("UPDATE review_feedback SET state = 'SILENT', reason = 'NO_FEEDBACK' WHERE state = 'OPEN'");

        PracticeMigrationFixture.upgradeBefore(database, "prod", INBOX_CHANGELOG);

        assertThat(jdbc.queryForList("""
                SELECT state FROM person_data_request
                WHERE selections_json::jsonb = '{"result":{"rows":[]}}'::jsonb
                  AND counts_json::jsonb = '{"result":3}'::jsonb
                  AND completed_json::jsonb = '{"result":{"count":3}}'::jsonb
                """, String.class)).containsExactlyInAnyOrder("PREVIEW", "ERASING", "FAILED");
        assertThat(jdbc.queryForObject("""
                SELECT selections_json::jsonb = '{"work_place_handoff":{"rows":[]},"result":{"rows":[]}}'::jsonb
                  AND counts_json::jsonb = '{"work_place_handoff":2,"result":3}'::jsonb
                  AND completed_json::jsonb = '{"work_place_handoff":{"count":2},"result":{"count":3}}'::jsonb
                FROM person_data_request WHERE state = 'COMPLETE'
                """, Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT tgenabled FROM pg_trigger WHERE tgrelid = 'public.person_data_request'::regclass
                    AND tgname = 'trg_person_data_request_reselected_exports'
                """, String.class)).isEqualTo("O");
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.work_place_handoff') IS NULL", Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForList("""
                SELECT r.feedback_producer FROM review r
                JOIN mentor_request m ON m.review_id = r.id AND m.workspace_id = r.workspace_id
                JOIN mentor_attempt a ON a.request_id = m.id
                WHERE m.state = 'FAILED' AND a.state = 'ENDED'
                """, String.class)).containsExactlyInAnyOrder("MENTOR", "WORK_PLACE");
        assertCancelledByEngineChange(jdbc, withoutJob, ordinary.review());

        applyInboxMigration(database);

        assertCancelledByEngineChange(jdbc, withoutJob, ordinary.review());
    }

    private static void assertCancelledByEngineChange(JdbcTemplate jdbc, UUID withoutJob, UUID ordinary) {
        assertThat(jdbc.queryForList(
                        "SELECT status || '/' || stop_reason FROM review WHERE id IN (?, ?)",
                        String.class,
                        withoutJob,
                        ordinary))
                .containsExactly("CANCELLED/ENGINE_CHANGED", "CANCELLED/ENGINE_CHANGED");
    }

    private static void openRequest(JdbcTemplate jdbc, UUID review) {
        UUID request = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mentor_request(id, owner_kind, account_id, work_place_id, kind, event_id, review_id,
                    workspace_id, version, state, opened_at, deadline)
                SELECT ?, owner_kind, account_id, work_place_id, 'REVIEW', id, review_id, workspace_id,
                    1, 'OPEN', now(), now() + interval '1 hour'
                FROM mentor_event WHERE workspace_id = 981101 AND review_id = ?
                """, request, review);
        jdbc.update(
                "UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE workspace_id = 981101 AND review_id = ?",
                request,
                review);
        jdbc.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, work_place_id, workspace_id)
                SELECT gen_random_uuid(), account_id, id, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), deadline, now(),
                    owner_kind, work_place_id, workspace_id FROM mentor_request WHERE id = ?
                """, request);
    }

    private static void applyInboxMigration(PostgreSQLTestContainer.TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", INBOX_CHANGELOG);
        }
    }
}
